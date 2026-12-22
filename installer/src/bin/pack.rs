//! `pack <setup program> <app folder> <version> <output>`: puts the app inside the setup program.
use std::fs::{self, File};
use std::io::{self, Write};
use std::path::Path;

#[path = "../ours.rs"]
mod ours;

fn size(dir: &Path) -> io::Result<u64> {
    let mut n = 0;
    for e in fs::read_dir(dir)? {
        let e = e?;
        n += if e.file_type()?.is_dir() { size(&e.path())? } else { e.metadata()?.len() };
    }
    Ok(n)
}

fn main() -> io::Result<()> {
    let a: Vec<String> = std::env::args().collect();
    let [_, program, app, version, output] = a.as_slice() else {
        panic!("pack <setup program> <app folder> <version> <output>")
    };
    for e in fs::read_dir(app)? {
        let name = e?.file_name();
        assert!(ours::ours(&name), "add {name:?} to ours.rs");
    }
    let mut enc = zstd::Encoder::new(Vec::new(), 19)?;
    enc.include_checksum(true)?;
    enc.multithread(std::thread::available_parallelism()?.get() as u32)?;
    let mut tar = tar::Builder::new(enc);
    tar.append_dir_all(".", app)?;
    let packed = tar.into_inner()?.finish()?;
    let mut out = File::create(output)?;
    io::copy(&mut File::open(program)?, &mut out)?;
    out.write_all(&packed)?;
    out.write_all(version.as_bytes())?;
    out.write_all(&(version.len() as u32).to_le_bytes())?;
    out.write_all(&size(Path::new(app))?.to_le_bytes())?;
    out.write_all(&(packed.len() as u64).to_le_bytes())?;
    out.write_all(b"MAGPIE01")?;
    println!("{} MB", out.metadata()?.len() / 1_000_000);
    Ok(())
}
