//! Servidor LAN minimo compatible con el protocolo Zibelan/ROZ (lineas de texto).
//! Pensado para dos o pocos jugadores en la misma red. Solo usa std.

use std::{
    collections::HashMap,
    io::{BufRead, BufReader, Write},
    net::{TcpListener, TcpStream},
    sync::{Arc, Mutex},
    thread,
};

struct Peer {
    stream: TcpStream,
    name: String,
    wp: Option<String>,
    partner: Option<u64>,
    lobby_room: Option<String>,
    pending_to: Option<u64>,
    ver: Option<String>,
    /// 7.3.11: ya mando el fin del combate (BYE).
    ended: bool,
}

#[derive(Default)]
struct State {
    peers: HashMap<u64, Peer>,
    next_id: u64,
    waiting: HashMap<String, u64>,
}

type Shared = Arc<Mutex<State>>;

fn send(state: &mut State, id: u64, line: &str) {
    if let Some(peer) = state.peers.get_mut(&id) {
        let mut data = line.as_bytes().to_vec();
        data.push(b'\n');
        let _ = peer.stream.write_all(&data);
    }
}

fn others(state: &State, id: u64) -> Vec<u64> {
    state.peers.keys().copied().filter(|other| *other != id).collect()
}

fn pair(state: &mut State, a: u64, b: u64) {
    eprintln!("[nj-lan] pareja {a} <-> {b}");
    let name_a = state.peers.get(&a).map(|p| p.name.clone()).unwrap_or_default();
    let name_b = state.peers.get(&b).map(|p| p.name.clone()).unwrap_or_default();
    if let Some(p) = state.peers.get_mut(&a) {
        p.partner = Some(b);
        p.pending_to = None;
        p.ended = false;
    }
    if let Some(p) = state.peers.get_mut(&b) {
        p.partner = Some(a);
        p.pending_to = None;
        p.ended = false;
    }
    send(state, a, &format!("START 1 {name_b}"));
    send(state, b, &format!("START 2 {name_a}"));
}

fn unpair(state: &mut State, id: u64, notify: bool) {
    let partner = state.peers.get_mut(&id).and_then(|p| p.partner.take());
    if let Some(other) = partner {
        if let Some(p) = state.peers.get_mut(&other) {
            if p.partner == Some(id) {
                p.partner = None;
            }
        }
        if notify {
            send(state, other, "PEER_LEFT");
        }
    }
}

fn handle_line(shared: &Shared, id: u64, line: &str) {
    let (command, rest) = match line.split_once(' ') {
        Some((c, r)) => (c, r),
        None => (line, ""),
    };
    let mut st = shared.lock().unwrap_or_else(|e| e.into_inner());
    match command {
        "WJOIN" | "HELLO" => {
            if let Some(p) = st.peers.get_mut(&id) {
                p.name = rest.trim().to_string();
            }
        },
        "WBUILD" => {
            send(&mut st, id, &format!("WOK {id}"));
        },
        "JOIN" => {
            let room = rest.trim().to_string();
            if let Some(p) = st.peers.get_mut(&id) {
                p.lobby_room = Some(room.clone());
            }
            match st.waiting.remove(&room) {
                Some(other) if other != id && st.peers.contains_key(&other) => pair(&mut st, other, id),
                _ => {
                    st.waiting.insert(room, id);
                    send(&mut st, id, "WAIT");
                },
            }
        },
        "WPOS" => {
            let name = st.peers.get(&id).map(|p| p.name.clone()).unwrap_or_default();
            let wp = format!("WP {id} {} {name}", rest.trim());
            if let Some(p) = st.peers.get_mut(&id) {
                p.wp = Some(wp.clone());
            }
            for other in others(&st, id) {
                send(&mut st, other, &wp);
            }
        },
        "WSYNC" => {
            let lines: Vec<String> = others(&st, id)
                .into_iter()
                .filter_map(|other| st.peers.get(&other).and_then(|p| p.wp.clone()))
                .collect();
            for wp in lines {
                send(&mut st, id, &wp);
            }
        },
        "WREQ" => {
            let (target, remainder) = rest.split_once(' ').unwrap_or((rest, ""));
            if let Ok(target) = target.trim().parse::<u64>() {
                // Reto cruzado: si el otro ya me ha retado a mi, ignoro este.
                if st.peers.get(&target).and_then(|p| p.pending_to) == Some(id) {
                    return;
                }
                // Juegos distintos: no se permite combatir, intercambiar ni regalar.
                let mine = st.peers.get(&id).and_then(|p| p.ver.clone());
                let theirs = st.peers.get(&target).and_then(|p| p.ver.clone());
                if let (Some(a), Some(b)) = (mine, theirs) {
                    if a != b {
                        eprintln!("[nj-lan] {id} y {target} tienen juegos distintos; se bloquea la solicitud");
                        // 7.3.19: tambien los mods de cada uno (la huella va como "huella|mod").
                        let mod_of = |v: &str| v.split_once('|').map(|(_, m)| m.trim().to_string()).unwrap_or_else(|| "original".to_string());
                        send(&mut st, id, &format!("WANS {target} -2 {}\u{1f}{}", mod_of(&b), mod_of(&a)));
                        return;
                    }
                }
                // Ocupado (ya en combate/intercambio con otro): se avisa y no se manda.
                let busy = match st.peers.get(&target).and_then(|p| p.partner.map(|o| (p.ended, o))) {
                    Some((ended, other)) => !ended && !st.peers.get(&other).map_or(true, |o| o.ended),
                    None => false,
                };
                if busy {
                    eprintln!("[nj-lan] {target} esta ocupado; se avisa a {id}");
                    send(&mut st, id, &format!("WANS {target} -3"));
                    return;
                }
                if let Some(p) = st.peers.get_mut(&id) {
                    p.pending_to = Some(target);
                }
                send(&mut st, target, &format!("WREQ {id} {}", remainder.trim()));
            }
        },
        "WANS" => {
            let (request, answer) = rest.split_once(' ').unwrap_or((rest, "0"));
            if let Ok(requester) = request.trim().parse::<u64>() {
                if answer.trim() == "1" {
                    pair(&mut st, requester, id);
                } else {
                    if let Some(p) = st.peers.get_mut(&requester) {
                        p.pending_to = None;
                    }
                    send(&mut st, requester, &format!("WANS {id} 0"));
                }
            }
        },
        "WCANCEL" => {
            let target = st.peers.get_mut(&id).and_then(|p| p.pending_to.take());
            if let Some(target) = target {
                send(&mut st, target, &format!("WCANCEL {id}"));
            }
        },
        "WSAY" => {
            for other in others(&st, id) {
                send(&mut st, other, &format!("WSAY {id} {rest}"));
            }
        },
        "WEXC" => {
            for other in others(&st, id) {
                send(&mut st, other, &format!("WEXC {id} {}", rest.trim()));
            }
        },
        "NJVER" => {
            let ver = rest.trim().to_string();
            eprintln!("[nj-lan] {id} usa el juego {ver}");
            if let Some(p) = st.peers.get_mut(&id) {
                p.ver = Some(ver);
            }
        },
        "WLIST" => {
            let my_ver = st.peers.get(&id).and_then(|p| p.ver.clone());
            let mut line = format!("WLIST {}", st.peers.len());
            for peer in st.peers.values() {
                line.push('\u{1d}');
                line.push_str(&peer.name);
                line.push('\u{1e}');
                line.push_str("LAN");
                line.push('\u{1e}');
                if let (Some(a), Some(b)) = (&my_ver, &peer.ver) {
                    if a != b {
                        line.push_str("otro juego");
                    }
                }
            }
            send(&mut st, id, &line);
        },
        "IN" | "SUM" | "MSG" => {
            if let Some(partner) = st.peers.get(&id).and_then(|p| p.partner) {
                send(&mut st, partner, line);
                // 7.3.11: "BYE\x1f..." (4259451f) es el fin del combate: los dos quedan libres.
                if command == "MSG" && rest.trim().to_ascii_lowercase().starts_with("4259451f") {
                    if let Some(p) = st.peers.get_mut(&id) {
                        p.ended = true;
                    }
                    let both = st.peers.get(&partner).map_or(true, |p| p.ended);
                    eprintln!("[nj-lan] fin de combate de {id} (rival {partner}); quedan libres: {both}");
                    if both {
                        unpair(&mut st, id, false);
                    }
                }
            } else {
                static SIN_PAREJA: std::sync::atomic::AtomicU32 = std::sync::atomic::AtomicU32::new(0);
                if SIN_PAREJA.fetch_add(1, std::sync::atomic::Ordering::Relaxed) < 20 {
                    eprintln!("[nj-lan] {command} de {id} sin pareja; no se reenvia");
                }
            }
        },
        "WEND" => {
            eprintln!("[nj-lan] WEND de {id}; se deshace la pareja y se avisa al rival");
            unpair(&mut st, id, true);
        },
        _ => {},
    }
}

fn client(shared: Shared, id: u64, stream: TcpStream) {
    let reader = match stream.try_clone() {
        Ok(s) => BufReader::new(s),
        Err(_) => return,
    };
    let mut motivo = String::from("cerro la conexion");
    for line in reader.split(b'\n') {
        let mut bytes = match line {
            Ok(bytes) => bytes,
            Err(error) => {
                motivo = format!("error de red: {error}");
                break
            },
        };
        if bytes.last() == Some(&b'\r') {
            bytes.pop();
        }
        let text = String::from_utf8_lossy(&bytes).to_string();
        if text.trim() == "BYE" {
            // 7.3.7: el juego manda BYE al salir de la sala del combate, no del servidor.
            // Solo se deshace la pareja; la conexion del mundo sigue abierta.
            eprintln!("[nj-lan] BYE de {id}: sale del combate, sigue conectado");
            let mut st = shared.lock().unwrap_or_else(|e| e.into_inner());
            unpair(&mut st, id, false);
            continue;
        }
        if !text.trim().is_empty() {
            handle_line(&shared, id, &text);
        }
    }
    eprintln!("[nj-lan] jugador {id} desconectado: {motivo}");
    let mut st = shared.lock().unwrap_or_else(|e| e.into_inner());
    unpair(&mut st, id, true);
    st.waiting.retain(|_, waiting| *waiting != id);
    st.peers.remove(&id);
    for other in others(&st, id) {
        send(&mut st, other, &format!("WDEL {id}"));
    }
}

/// Acepta conexiones para siempre. Cada jugador recibe un id a partir de 10.
pub fn serve(listener: TcpListener) {
    let shared: Shared = Arc::new(Mutex::new(State { next_id: 10, ..Default::default() }));
    for stream in listener.incoming() {
        let Ok(stream) = stream else { continue };
        let _ = stream.set_nodelay(true);
        let id = {
            let mut st = shared.lock().unwrap_or_else(|e| e.into_inner());
            let id = st.next_id;
            st.next_id += 1;
            let Ok(write) = stream.try_clone() else { continue };
            st.peers.insert(id, Peer {
                stream: write,
                name: String::from("Jugador"),
                wp: None,
                partner: None,
                lobby_room: None,
                pending_to: None,
                ver: None,
                ended: false,
            });
            send(&mut st, id, &format!("WELCOME {id}"));
            id
        };
        let shared = shared.clone();
        thread::spawn(move || client(shared, id, stream));
    }
}
