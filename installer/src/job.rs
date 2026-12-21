//! Installing, updating and removing. Used by the window and by `--silent`.
use std::fs;
use std::path::{Path, PathBuf};
use std::time::Duration;

use crate::payload::Payload;
use crate::system::{self, EXE};

pub enum Fail {
    /// The app is open; ask the user before closing it.
    Running,
    Other(String),
}

impl<E: std::fmt::Display> From<E> for Fail {
    fn from(e: E) -> Self {
        Fail::Other(e.to_string())
    }
}

pub struct Install {
    pub dir: PathBuf,
    pub desktop: bool,
    pub close_app: bool,
    /// Off only when testing: leaves shortcuts, the app list and the old MSI alone.
    pub integrate: bool,
}

/// `Magpie` inside whatever folder was picked, so other files there are never touched.
pub fn own_folder(picked: &Path) -> PathBuf {
    if picked.file_name().is_some_and(|n| n.eq_ignore_ascii_case("Magpie")) { picked.into() } else { picked.join("Magpie") }
}

fn beside(dir: &Path, suffix: &str) -> PathBuf {
    let mut n = dir.file_name().unwrap().to_owned();
    n.push(suffix);
    dir.with_file_name(n)
}

/// Virus scanners, and the app for a moment after it ends, hold on to files: try for a while.
fn patiently(f: impl Fn() -> std::io::Result<()>) -> std::io::Result<()> {
    let mut last = Ok(());
    for _ in 0..24 {
        last = f();
        if last.is_ok() {
            break;
        }
        std::thread::sleep(Duration::from_millis(250));
    }
    last
}

fn rename(from: &Path, to: &Path) -> std::io::Result<()> {
    patiently(|| fs::rename(from, to))
}

fn remove(dir: &Path) -> std::io::Result<()> {
    patiently(|| if dir.exists() { fs::remove_dir_all(dir) } else { Ok(()) })
}

pub fn install(p: &Payload, o: &Install, progress: &dyn Fn(f32)) -> Result<(), Fail> {
    let me = std::env::current_exe()?;
    if o.dir == system::data_dir() {
        return Err(Fail::Other("이 폴더는 앱 데이터가 쓰는 곳이라 고를 수 없습니다".into()));
    }
    let ours = o.dir.join(EXE).is_file();
    if !ours && fs::read_dir(&o.dir).is_ok_and(|mut d| d.next().is_some()) {
        return Err(Fail::Other(format!("폴더에 다른 파일이 있습니다: {}", o.dir.display())));
    }
    let msi = if o.integrate { system::old_msi(system::OLD_MSI) } else { vec![] };
    let mut busy = vec![o.dir.clone()];
    if !msi.is_empty() {
        busy.push(system::data_dir()); // where the MSI put the program
    }
    if !system::running(&busy).is_empty() && !(o.close_app && system::close(&busy, Duration::from_secs(10))) {
        return Err(Fail::Running);
    }

    // Unpack next to the old copy, then swap: a failure halfway leaves the old one working.
    let (new, old) = (beside(&o.dir, ".new"), beside(&o.dir, ".old"));
    let _ = fs::remove_dir_all(&new);
    let _ = fs::remove_dir_all(&old);
    fs::create_dir_all(&new)?;
    let unpacked = p.extract(&me, &new, progress).and_then(|_| p.copy_program(&me, &new.join("uninstall.exe")));
    if let Err(e) = unpacked {
        let _ = fs::remove_dir_all(&new);
        return Err(e.into());
    }
    if o.dir.exists() && let Err(e) = rename(&o.dir, &old) {
        let _ = fs::remove_dir_all(&new);
        return Err(e.into());
    }
    if let Err(e) = rename(&new, &o.dir) {
        let _ = rename(&old, &o.dir);
        let _ = fs::remove_dir_all(&new);
        return Err(e.into());
    }
    let _ = remove(&old);

    if o.integrate {
        let data = system::data_dir();
        system::move_data(&data.with_file_name("Magpie.keep"), &data)?; // an earlier try was cut short
        for code in msi {
            // Failing to remove it is no reason to undo the new version: both can be there.
            let _ = system::remove_msi(&code, &data);
        }
        system::register(&o.dir, &p.version, p.unpacked)?;
        system::make_shortcuts(&o.dir, o.desktop)?;
    }
    Ok(())
}

pub fn uninstall(dir: &Path, data: bool, close_app: bool, integrate: bool) -> Result<(), Fail> {
    // Both files: only a folder this installer made is ever deleted.
    if !dir.join(EXE).is_file() || !dir.join("uninstall.exe").is_file() {
        return Err(Fail::Other(format!("까치가 설치된 폴더가 아닙니다: {}", dir.display())));
    }
    let busy = [dir.to_path_buf()];
    if !system::running(&busy).is_empty() && !(close_app && system::close(&busy, Duration::from_secs(10))) {
        return Err(Fail::Running);
    }
    // Renamed first: when something in it is still in use nothing gets deleted.
    let old = beside(dir, ".old");
    let _ = fs::remove_dir_all(&old);
    rename(dir, &old)?;
    remove(&old)?;
    if integrate {
        system::remove_shortcuts();
        system::unregister();
    }
    if data {
        let d = system::data_dir();
        for n in system::DATA {
            let _ = if d.join(n).is_dir() { fs::remove_dir_all(d.join(n)) } else { fs::remove_file(d.join(n)) };
        }
        let _ = fs::remove_dir(&d); // only when nothing else is left in it
    }
    Ok(())
}
