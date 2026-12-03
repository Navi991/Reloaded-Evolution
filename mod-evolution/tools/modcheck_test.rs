
#[cfg(test)]
mod zz_check {
    use super::*;
    #[test]
    fn modcheck() {
        let exe = std::env::var("MODCHECK_EXE").unwrap();
        let dir = std::env::var("MODCHECK_DIR").unwrap();
        let mut bytes = fs::read(exe).unwrap();
        let a = gm8exe::reader::from_exe(&mut bytes, None::<fn(&str)>, false, true).unwrap();
        let ov = load_scripts(Path::new(&dir)).unwrap();
        { let mut m = overrides().write().unwrap(); m.clear(); for (k, v) in ov { m.insert(k, v); } }
        let scripts = append_new_scripts(a.scripts);
        let mut c = crate::gml::Compiler::new();
        fn reg<T>(c: &mut crate::gml::Compiler, xs: &[Option<T>], f: fn(&T) -> &gm8exe::asset::PascalString) {
            xs.iter().enumerate().filter_map(|(i, x)| x.as_ref().map(|x| (i, x))).for_each(|(i, x)| c.register_constant(f(x).0.clone(), i as f64));
        }
        reg(&mut c, &a.objects, |x| &x.name); reg(&mut c, &a.sprites, |x| &x.name); reg(&mut c, &a.sounds, |x| &x.name);
        reg(&mut c, &a.backgrounds, |x| &x.name); reg(&mut c, &a.paths, |x| &x.name); reg(&mut c, &a.fonts, |x| &x.name);
        reg(&mut c, &a.timelines, |x| &x.name); reg(&mut c, &scripts, |x| &x.name); reg(&mut c, &a.rooms, |x| &x.name);
        for (i, x) in scripts.iter().enumerate() { if let Some(x) = x { c.register_script(x.name.0.clone(), i); } }
        for (i, k) in a.constants.iter().enumerate() { c.register_user_constant(k.name.0.clone(), i); }
        let (mut ok, mut bad) = (0, 0);
        for s in scripts.iter().flatten() {
            let name = s.name.to_string();
            if let Some(src) = script_override(&name) {
                match c.compile(&src) { Ok(_) => ok += 1, Err(e) => { bad += 1; println!("ERR {name}: {e}"); } }
            }
        }
        println!("compilados {ok} errores {bad}");
    }
}
