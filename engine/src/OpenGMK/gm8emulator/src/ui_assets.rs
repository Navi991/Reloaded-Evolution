//! Exports the art the desktop launcher shows on its save-slot cards.
//!
//! The launcher reads the game's `.nfo` summaries and needs two pictures per slot: the player
//! character (`prota_<sprite>.png`) and the current Pokémon (`pkmn_<id>.png`). Both are exported
//! as plain PNGs into `data/cache/ui/`, either on demand (`--ui-assets DIR`) or once when the game
//! starts and the files are missing or stale.
//!
//! Sprites embedded in the `.exe` store their pixels as BGRA (the same order `.gmspr` files use),
//! while `image::RgbaImage` expects RGBA, so the red and blue channels are swapped before saving.

use std::{
    fs,
    io::{self, BufReader},
    path::{Path, PathBuf},
    time::SystemTime,
};

use image::{codecs::gif::GifDecoder, AnimationDecoder, ImageFormat, RgbaImage};

/// Where the running game leaves the exported art, relative to the game directory.
pub const CACHE_DIR: &str = "data/cache/ui";

/// A save slot and the two asset ids its `.nfo` points at.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SlotArt {
    /// Slot number from `reloaded<N>.nfo`.
    pub slot: u32,
    /// The `.nfo` this slot was read from.
    pub nfo: PathBuf,
    /// Sprite id of the player character (`sprite_prota`, 5th non-empty line).
    pub sprite_id: i32,
    /// Pokémon id of the current party lead (`pkmn_actual`, 6th non-empty line).
    pub pkmn_id: i32,
}

/// Parses a `reloaded<N>.nfo` summary and returns `(sprite_id, pkmn_id)`.
///
/// The files use CRLF, occasionally have blank lines, and are not guaranteed to be UTF-8 (the
/// name line may contain Shift-JIS), so only the two numeric lines we need are interpreted. The
/// first four non-empty lines are name, seen, caught and place; lines 5 and 6 are the ids.
pub fn parse_slot_nfo(text: &str) -> Option<(i32, i32)> {
    let mut lines = text
        .split('\n')
        .map(str::trim)
        .filter(|line| !line.is_empty());
    // name, seen, caught, place
    lines.next()?;
    lines.next()?;
    lines.next()?;
    lines.next()?;
    let sprite_id = lines.next()?.parse::<i32>().ok()?;
    let pkmn_id = lines.next()?.parse::<i32>().ok()?;
    Some((sprite_id, pkmn_id))
}

/// Lists the `data/partidas/reloaded<N>.nfo` summaries of a game directory, sorted by slot.
///
/// Backup names such as `reloaded1_bk.nfo` are skipped because their suffix is not numeric.
pub fn collect_slots(game_dir: &Path) -> io::Result<Vec<SlotArt>> {
    let dir = game_dir.join("data").join("partidas");
    let entries = match fs::read_dir(&dir) {
        Ok(entries) => entries,
        Err(error) if error.kind() == io::ErrorKind::NotFound => return Ok(Vec::new()),
        Err(error) => return Err(error),
    };

    let mut slots = Vec::new();
    for entry in entries {
        let entry = entry?;
        let path = entry.path();
        if !path.is_file() {
            continue
        }
        let Some(file_name) = path.file_name().and_then(|name| name.to_str()) else { continue };
        let Some(stem) = file_name.strip_suffix(".nfo") else { continue };
        let Some(number) = stem.strip_prefix("reloaded") else { continue };
        if number.is_empty() || !number.bytes().all(|byte| byte.is_ascii_digit()) {
            continue
        }
        let Ok(slot) = number.parse::<u32>() else { continue };

        let text = fs::read(&path)?;
        let text = String::from_utf8_lossy(&text);
        let Some((sprite_id, pkmn_id)) = parse_slot_nfo(&text) else {
            eprintln!("[ui-assets] {}: no se pudieron leer los ids de sprite/pokemon", path.display());
            continue
        };
        slots.push(SlotArt { slot, nfo: path, sprite_id, pkmn_id });
    }
    slots.sort_by_key(|slot| slot.slot);
    Ok(slots)
}

/// Exports every slot's PNGs, parsing the sprites out of the `.exe`, and returns the number of
/// files written (fresh files are skipped). `game_dir` is the directory containing `data/`.
pub fn export_slot_art(game_dir: &Path, exe_path: &Path, out_dir: &Path) -> io::Result<usize> {
    let mut bytes = fs::read(exe_path)?;
    let assets = gm8exe::reader::from_exe(&mut bytes, None::<fn(&str)>, false, true)
        .map_err(|error| io::Error::new(io::ErrorKind::InvalidData, format!("failed to parse exe: {error}")))?;
    let mut sprite_frame = |id: i32| sprite_rgba(&assets.sprites, id);
    export_slots(game_dir, exe_path, out_dir, &mut sprite_frame)
}

/// Same as [`export_slot_art`] but returns no count; used by the `--ui-assets` command line flag.
pub fn export_all(game_dir: &Path, exe_path: &Path, out_dir: &Path) -> io::Result<()> {
    fs::create_dir_all(out_dir)?;
    let written = export_slot_art(game_dir, exe_path, out_dir)?;
    println!("ui-assets: {} PNG(s) exportados a {}", written, out_dir.display());
    Ok(())
}

/// Exports every slot using sprites from an already parsed `.exe`, avoiding a second parse at
/// startup. `assets` is left untouched. A game without slot summaries is left alone.
pub fn export_from_assets(
    assets: &gm8exe::GameAssets,
    game_dir: &Path,
    exe_path: &Path,
    out_dir: &Path,
) -> io::Result<usize> {
    let mut sprite_frame = |id: i32| sprite_rgba(&assets.sprites, id);
    export_slots(game_dir, exe_path, out_dir, &mut sprite_frame)
}

fn export_slots(
    game_dir: &Path,
    exe_path: &Path,
    out_dir: &Path,
    sprite_frame: &mut dyn FnMut(i32) -> Option<(u32, u32, Vec<u8>)>,
) -> io::Result<usize> {
    let slots = collect_slots(game_dir)?;
    if slots.is_empty() {
        return Ok(0)
    }
    fs::create_dir_all(out_dir)?;
    let exe_modified = modified(exe_path);
    let mut written = 0;

    for slot in &slots {
        let prota_path = out_dir.join(format!("prota_{}.png", slot.sprite_id));
        let nfo_modified = modified(&slot.nfo);
        if slot.sprite_id >= 0 && !is_fresh(&prota_path, &[nfo_modified, exe_modified]) {
            match sprite_frame(slot.sprite_id) {
                Some((width, height, rgba)) => match save_png(&prota_path, width, height, rgba) {
                    Ok(()) => written += 1,
                    Err(error) => {
                        eprintln!("[ui-assets] {}: no se pudo escribir: {}", prota_path.display(), error)
                    },
                },
                None => eprintln!(
                    "[ui-assets] partida {}: el sprite {} no existe en el .exe",
                    slot.slot, slot.sprite_id
                ),
            }
        }

        let pkmn_path = out_dir.join(format!("pkmn_{}.png", slot.pkmn_id));
        let Some((gif_path, gif_modified)) = find_pokemon(game_dir, slot.pkmn_id) else {
            eprintln!("[ui-assets] partida {}: no hay GIF para el pokemon {}", slot.slot, slot.pkmn_id);
            continue
        };
        if !is_fresh(&pkmn_path, &[Some(gif_modified)]) {
            match first_gif_frame(&gif_path) {
                Ok(image) => match save_image(&pkmn_path, image) {
                    Ok(()) => written += 1,
                    Err(error) => {
                        eprintln!("[ui-assets] {}: no se pudo escribir: {}", pkmn_path.display(), error)
                    },
                },
                Err(error) => eprintln!("[ui-assets] {}: {}", gif_path.display(), error),
            }
        }
    }

    Ok(written)
}

/// The first frame of an exe sprite as RGBA, or `None` when the id has no sprite/frame.
fn sprite_rgba(sprites: &[Option<Box<gm8exe::asset::sprite::Sprite>>], id: i32) -> Option<(u32, u32, Vec<u8>)> {
    if id < 0 {
        return None
    }
    let sprite = sprites.get(id as usize)?.as_ref()?;
    let frame = sprite.frames.first()?;
    let mut data = frame.data.to_vec();
    // Exe frames are BGRA; PNG/RgbaImage want RGBA.
    crate::util::bgra2rgba(&mut data);
    Some((frame.width, frame.height, data))
}

/// Finds `data/pkmn/<id>.gif`, falling back to `data/pkmn_shiny/<id>.gif`.
fn find_pokemon(game_dir: &Path, id: i32) -> Option<(PathBuf, SystemTime)> {
    if id < 0 {
        return None
    }
    let name = format!("{id}.gif");
    for folder in ["pkmn", "pkmn_shiny"] {
        let path = game_dir.join("data").join(folder).join(&name);
        if let Some(modified) = modified(&path) {
            return Some((path, modified))
        }
    }
    None
}

/// The first frame of a GIF as RGBA. Only the first frame is needed for a card thumbnail.
/// 7.3.21: primer fotograma cuyo dibujo ocupa casi tanto como el que mas (personaje entero y quieto).
fn nj_still_gif_frame(path: &Path) -> io::Result<RgbaImage> {
    let file = fs::File::open(path)?;
    let decoder = GifDecoder::new(BufReader::new(file)).map_err(image_error)?;
    let mut frames: Vec<(usize, RgbaImage)> = Vec::new();
    for frame in decoder.into_frames().take(80) {
        let Ok(frame) = frame else { break };
        let buffer = frame.into_buffer();
        let solid = buffer.pixels().filter(|p| p.0[3] > 40).count();
        frames.push((solid, buffer));
    }
    let most = frames.iter().map(|f| f.0).max().unwrap_or(0);
    if most == 0 {
        return Err(io::Error::new(io::ErrorKind::InvalidData, "GIF sin dibujo"))
    }
    let pick = frames.iter().position(|f| f.0 * 100 >= most * 85).unwrap_or(0);
    Ok(frames.swap_remove(pick).1)
}

fn first_gif_frame(path: &Path) -> io::Result<RgbaImage> {
    let file = fs::File::open(path)?;
    let decoder = GifDecoder::new(BufReader::new(file)).map_err(image_error)?;
    let frame = decoder
        .into_frames()
        .next()
        .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "GIF has no frames"))?
        .map_err(image_error)?;
    Ok(frame.into_buffer())
}

/// Writes a PNG atomically through a temporary file, so a killed process leaves no half image.
fn save_png(path: &Path, width: u32, height: u32, rgba: Vec<u8>) -> io::Result<()> {
    let image = RgbaImage::from_raw(width, height, rgba).ok_or_else(|| {
        io::Error::new(io::ErrorKind::InvalidData, format!("pixel buffer does not match {width}x{height}"))
    })?;
    save_image(path, image)
}

fn save_image(path: &Path, image: RgbaImage) -> io::Result<()> {
    let tmp = path.with_extension("png.tmp");
    image.save_with_format(&tmp, ImageFormat::Png).map_err(image_error)?;
    if let Err(error) = fs::rename(&tmp, path) {
        // Windows refuses to rename over an existing file, so replace it explicitly.
        if fs::remove_file(path).is_ok() {
            if fs::rename(&tmp, path).is_ok() {
                return Ok(())
            }
        }
        fs::remove_file(&tmp).ok();
        return Err(error)
    }
    Ok(())
}

/// Whether `path` exists and is at least as new as every source it was generated from.
fn is_fresh(path: &Path, sources: &[Option<SystemTime>]) -> bool {
    let Ok(metadata) = fs::metadata(path) else { return false };
    if !metadata.is_file() {
        return false
    }
    let Ok(written) = metadata.modified() else { return false };
    !sources.is_empty() && sources.iter().all(|source| source.map(|time| written >= time).unwrap_or(false))
}

fn modified(path: &Path) -> Option<SystemTime> {
    fs::metadata(path).and_then(|metadata| metadata.modified()).ok()
}

fn image_error(error: image::ImageError) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, error)
}

#[cfg(test)]
mod tests {
    use super::parse_slot_nfo;

    #[test]
    fn parses_crlf_nfo_with_known_ids() {
        let nfo = "Blaze\r\n929\r\n570\r\nCentro Pok&{e}mon\r\n1860\r\n448\r\n20260802";
        assert_eq!(parse_slot_nfo(nfo), Some((1860, 448)));
    }

    #[test]
    fn parses_crlf_nfo_with_blank_lines_and_sprite_1383() {
        let nfo = "Mark\r\n\r\n6\r\n1\r\n\r\nRuta 1\r\n\r\n1383\r\n\r\n448\r\n\r\n20260802\r\n";
        assert_eq!(parse_slot_nfo(nfo), Some((1383, 448)));
    }

    #[test]
    fn parses_lf_nfo() {
        let nfo = "Saul\n493\n66\nCiudad Antares\n42\n445\n20260802";
        assert_eq!(parse_slot_nfo(nfo), Some((42, 445)));
    }

    #[test]
    fn rejects_incomplete_or_non_numeric_nfos() {
        assert_eq!(parse_slot_nfo(""), None);
        assert_eq!(parse_slot_nfo("Name\r\n1\r\n2\r\nPlace\r\n"), None);
        assert_eq!(parse_slot_nfo("Name\r\n1\r\n2\r\nPlace\r\nsprite\r\n448\r\n20260802"), None);
        assert_eq!(parse_slot_nfo("Name\r\n1\r\n2\r\nPlace\r\n1383\r\npkmn\r\n20260802"), None);
    }
}


/// Reloaded Evolution: deja `data/cache/ui/pkmn_<id>.png` para el equipo del inicio de la app.
pub fn nj_export_pokemon(game_dir: &Path, id: i32) {
    let out_dir = game_dir.join(CACHE_DIR);
    let out = out_dir.join(format!("pkmn_{id}.png"));
    if out.is_file() {
        return
    }
    let Some((gif, _)) = find_pokemon(game_dir, id) else {
        eprintln!("[nj-equipo] no hay GIF para el pokemon {id}");
        return
    };
    let _ = fs::create_dir_all(&out_dir);
    match first_gif_frame(&gif) {
        Ok(image) => {
            if let Err(error) = save_image(&out, image) {
                eprintln!("[nj-equipo] {}: {error}", out.display());
            }
        },
        Err(error) => eprintln!("[nj-equipo] {}: {error}", gif.display()),
    }
}


/// Reloaded Evolution: deja `data/cache/ui/trainer_<n>.png` (primer fotograma de data/trainer/<n>.gif).
pub fn nj_export_trainer(game_dir: &Path, n: i32) {
    let out_dir = game_dir.join(CACHE_DIR);
    let out = out_dir.join(format!("trainer_{n}.png"));
    if out.is_file() {
        return
    }
    let gif = game_dir.join("data").join("trainer").join(format!("{n}.gif"));
    if !gif.is_file() {
        eprintln!("[nj-equipo] no hay {}", gif.display());
        return
    }
    let _ = fs::create_dir_all(&out_dir);
    match first_gif_frame(&gif) {
        Ok(image) => {
            if let Err(error) = save_image(&out, image) {
                eprintln!("[nj-equipo] {}: {error}", out.display());
            }
        },
        Err(error) => eprintln!("[nj-equipo] {}: {error}", gif.display()),
    }
}


/// Reloaded Evolution 7.3.15: numero de entrenador de cada skin 11-361 (tabla ValorTrainerTrucado).
pub const NJ_SKIN_TRAINERS: [i32; 351] = [20,1,85,192,3017,3018,70,77,109,200,107,108,114,115,111,112,136,131,132,144,145,146,147,173,149,183,184,185,186,189,190,191,2,3,8,7,12,13,9,177,29,4,5,118,30,116,117,119,178,63,59,55,6,126,14,15,38,39,40,41,37,31,32,33,17,18,65,56,58,57,16,76,73,74,72,75,54,52,53,127,128,139,19,69,403,35,60,48,36,42,124,43,125,64,66,47,129,130,34,187,44,45,46,61,123,400,401,402,412,140,141,142,120,121,71,86,50,49,51,122,67,62,68,133,134,135,137,138,150,151,176,21,22,27,28,3052,84,2108,10,11,104,82,23,24,105,83,25,26,78,79,80,81,155,156,160,157,158,159,161,162,163,164,165,166,167,168,174,175,152,153,169,170,154,171,172,90,95,91,94,93,102,92,88,89,100,98,96,97,101,103,99,113,87,106,143,148,188,193,194,195,196,197,198,199,201,202,203,204,205,110,206,179,180,181,182,2001,2002,2003,2004,2005,2006,2007,2008,2009,2101,2102,2103,2104,2105,2106,2107,2201,2202,2203,2204,2205,2206,2207,2208,2301,2302,2303,2304,2305,2306,2307,2308,2309,2401,2402,2403,2404,2405,2406,2407,2408,2501,2502,2503,2504,2505,2506,2507,2508,2509,2510,2511,2512,2601,2602,2603,2604,2605,2606,2607,2608,2609,2701,2702,2703,2704,2705,2706,2707,2708,3021,3022,3023,3024,3001,3002,3003,3004,3005,3006,3007,3008,3009,3010,3011,3012,3013,3014,3015,3016,3019,3020,3025,3026,3027,3028,3029,3030,3031,3032,3033,3034,3035,3036,3037,3038,3039,3040,3041,3042,4001,4002,4003,4004,4005,4006,4007,4008,4009,4010,4011,4012,601,701,602,702,603,703,604,704,605,705,606,706,607,707];

pub fn nj_trim(image: RgbaImage) -> RgbaImage {
    let (w, h) = image.dimensions();
    let (mut x0, mut y0, mut x1, mut y1) = (w, h, 0u32, 0u32);
    for (x, y, px) in image.enumerate_pixels() {
        if px[3] > 0 {
            x0 = x0.min(x);
            y0 = y0.min(y);
            x1 = x1.max(x);
            y1 = y1.max(y);
        }
    }
    if x1 < x0 || y1 < y0 {
        return image
    }
    image::imageops::crop_imm(&image, x0, y0, x1 - x0 + 1, y1 - y0 + 1).to_image()
}

/// Prepara (una vez, en segundo plano) las copias recortadas de las 361 skins.
pub fn nj_skin_previews(game_dir: PathBuf) {
    std::thread::spawn(move || {
        let out_dir = game_dir.join(CACHE_DIR);
        let _ = fs::create_dir_all(&out_dir);
        let mark = out_dir.join("skins_v2.txt");
        if !mark.is_file() {
            for n in 11..=347 {
                let _ = fs::remove_file(out_dir.join(format!("skin_{n}.png")));
            }
            let _ = fs::write(&mark, "2");
        }
        let mut made = 0;
        let mut missing = Vec::new();
        for n in 1..=361i32 {
            let out = out_dir.join(format!("skin_{n}.png"));
            if out.is_file() {
                continue
            }
            let source = if n <= 10 {
                let base = out_dir.join(format!("base_{n}.png"));
                if !base.is_file() {
                    continue
                }
                image::open(&base).map(|i| i.to_rgba8()).map_err(|e| io::Error::new(io::ErrorKind::Other, e.to_string()))
            } else {
                let t = NJ_SKIN_TRAINERS[(n - 11) as usize];
                let gif = game_dir.join("data").join("trainer").join(format!("{t}.gif"));
                if !gif.is_file() {
                    missing.push(n);
                    continue
                }
                nj_still_gif_frame(&gif)
            };
            match source {
                Ok(image) => {
                    if save_image(&out, nj_trim(image)).is_ok() {
                        made += 1;
                    }
                },
                Err(error) => eprintln!("[nj-skin] skin {n}: {error}"),
            }
        }
        eprintln!("[nj-skin] copias de skins hechas: {made}; sin dibujo: {missing:?}");
    });
}
