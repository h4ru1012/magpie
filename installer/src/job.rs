//! Installing, updating and removing. Used by the window and by `--silent`.
use std::fs;
use std::path::{Path, PathBuf};
use std::time::Duration;

use crate::ours::ours;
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

// Names nobody else would give a folder: what is found under them gets deleted.
const NEW: &str = ".magpie-new";
const OLD: &str = ".magpie-old";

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

/// Moves what the user keeps in the app's folder (videos, even) from the old copy to where it was.
fn keep_others(old: &Path, dir: &Path) -> std::io::Result<()> {
    for e in fs::read_dir(old)? {
        let name = e?.file_name();
        // The last two are Windows' own notes on how it shows a folder.
        if ours(&name) || name.eq_ignore_ascii_case("desktop.ini") || name.eq_ignore_ascii_case("Thumbs.db") {
            continue;
        }
        fs::create_dir_all(dir)?;
        let (mut to, mut i) = (dir.join(&name), 2);
        while to.exists() {
            to = dir.join(format!("({i}) {}", name.to_string_lossy()));
            i += 1;
        }
        rename(&old.join(&name), &to)?;
    }
    Ok(())
}

/// Finishes what a run that was cut short left in `old`: it may be the only copy.
fn settle(old: &Path, dir: &Path) -> std::io::Result<()> {
    if !old.exists() {
        return Ok(());
    }
    if !dir.exists() {
        return rename(old, dir);
    }
    keep_others(old, dir)?;
    remove(old)
}

pub fn install(p: &Payload, o: &Install, progress: &dyn Fn(f32)) -> Result<(), Fail> {
    let me = std::env::current_exe()?;
    if o.dir == system::data_dir() {
        return Err(Fail::Other("이 폴더는 앱 데이터가 쓰는 곳이라 고를 수 없습니다".into()));
    }
    let (new, old) = (beside(&o.dir, NEW), beside(&o.dir, OLD));
    settle(&old, &o.dir)?;
    if !o.dir.join(EXE).is_file() && fs::read_dir(&o.dir).is_ok_and(|mut d| d.next().is_some()) {
        return Err(Fail::Other(format!("폴더에 다른 파일이 있습니다: {}", o.dir.display())));
    }
    let msi = if o.integrate { system::old_msi(system::OLD_MSI) } else { vec![] };
    let mut busy = vec![o.dir.clone()];
    let before = if o.integrate { system::installed().map(|(d, _)| d) } else { None };
    busy.extend(before.clone().filter(|d| replaced(d, &o.dir)));
    if !msi.is_empty() {
        busy.push(system::data_dir()); // where the MSI put the program
    }
    if !system::running(&busy).is_empty() && !(o.close_app && system::close(&busy, Duration::from_secs(10))) {
        return Err(Fail::Running);
    }

    // Unpack next to the old copy, then swap: a failure halfway leaves the old one working.
    let _ = fs::remove_dir_all(&new);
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
    // If this fails nothing is lost: the next run tries again.
    let _ = settle(&old, &o.dir);

    if o.integrate {
        let data = system::data_dir();
        system::move_data(&data.with_file_name("Magpie.keep"), &data)?; // an earlier try was cut short
        for code in msi {
            // Failing to remove it is no reason to undo the new version: both can be there.
            let _ = system::remove_msi(&code, &data);
        }
        system::register(&o.dir, &p.version, p.unpacked)?;
        // Nothing points to the copy in the folder used before any more. If it stays, no harm is done.
        if let Some(d) = before.filter(|d| replaced(d, &o.dir)) {
            let _ = remove_copy(&d);
        }
        system::make_shortcuts(&o.dir, o.desktop)?;
    }
    Ok(())
}

/// Both files: only a folder this installer made is ever deleted.
fn made_here(dir: &Path) -> bool {
    dir.join(EXE).is_file() && dir.join("uninstall.exe").is_file()
}

/// Whether installing into `now` leaves behind an own copy in `before`.
fn replaced(before: &Path, now: &Path) -> bool {
    let (Ok(b), low) = (fs::canonicalize(before), |p: &Path| PathBuf::from(p.display().to_string().to_lowercase())) else { return false };
    // The new folder may not exist yet, but some folder above it does.
    let Some(n) = now.ancestors().find_map(|a| Some(fs::canonicalize(a).ok()?.join(now.strip_prefix(a).ok()?))) else { return false };
    let (b, n) = (low(&b), low(&n));
    made_here(before) && !n.starts_with(&b) && !b.starts_with(&n)
}

/// Renamed first: when something in it is still in use nothing gets deleted. What is not ours stays.
fn remove_copy(dir: &Path) -> std::io::Result<()> {
    let old = beside(dir, OLD);
    settle(&old, dir)?;
    rename(dir, &old)?;
    keep_others(&old, dir)?;
    remove(&old)
}

pub fn uninstall(dir: &Path, data: bool, close_app: bool, integrate: bool) -> Result<(), Fail> {
    if !made_here(dir) {
        return Err(Fail::Other(format!("까치가 설치된 폴더가 아닙니다: {}", dir.display())));
    }
    let busy = [dir.to_path_buf()];
    if !system::running(&busy).is_empty() && !(close_app && system::close(&busy, Duration::from_secs(10))) {
        return Err(Fail::Running);
    }
    remove_copy(dir)?;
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_an_own_copy_elsewhere_is_replaced() {
        let t = std::env::temp_dir().join(format!("magpie-job-{}", std::process::id()));
        let (a, b, plain) = (t.join("A").join("Magpie"), t.join("B").join("Magpie"), t.join("C"));
        for d in [&a, &plain] {
            fs::create_dir_all(d).unwrap();
            fs::write(d.join(EXE), "x").unwrap();
        }
        fs::write(a.join("uninstall.exe"), "x").unwrap();
        assert!(replaced(&a, &b)); // not there yet
        assert!(!replaced(&a, &a));
        assert!(!replaced(&a, Path::new(&a.display().to_string().to_uppercase())));
        assert!(!replaced(&a, &a.join("sub").join("Magpie")));
        assert!(!replaced(&a, &t.join("A")));
        assert!(!replaced(&plain, &b)); // no uninstall.exe: not ours
        // A folder the user named Magpie.old is not touched.
        let mine = t.join("A").join("Magpie.old");
        fs::create_dir_all(&mine).unwrap();
        fs::write(mine.join("video.mp4"), "x").unwrap();
        remove_copy(&a).unwrap();
        assert!(!a.exists() && mine.join("video.mp4").is_file());
        fs::remove_dir_all(&t).unwrap();
    }

    #[test]
    fn what_the_user_keeps_there_stays() {
        let t = std::env::temp_dir().join(format!("magpie-keep-{}", std::process::id()));
        let dir = t.join("Magpie");
        let fill = |d: &Path| {
            fs::create_dir_all(d.join("app")).unwrap();
            for n in [EXE, "uninstall.exe", "desktop.ini", "a.mp4"] {
                fs::write(d.join(n), "x").unwrap();
            }
        };
        let names = |d: &Path| {
            let mut n: Vec<_> = fs::read_dir(d).unwrap().map(|e| e.unwrap().file_name().into_string().unwrap()).collect();
            n.sort();
            n
        };
        fill(&dir);
        remove_copy(&dir).unwrap();
        assert_eq!(names(&dir), ["a.mp4"]);
        assert_eq!(names(&t), ["Magpie"]);
        // Cut short after the new copy came in: a second file of the name is kept too.
        fill(&beside(&dir, OLD));
        settle(&beside(&dir, OLD), &dir).unwrap();
        assert_eq!(names(&dir), ["(2) a.mp4", "a.mp4"]);
        // Cut short before that: the old copy comes back whole.
        fs::remove_dir_all(&dir).unwrap();
        fill(&beside(&dir, OLD));
        settle(&beside(&dir, OLD), &dir).unwrap();
        assert!(dir.join(EXE).is_file() && dir.join("a.mp4").is_file());
        assert_eq!(names(&t), ["Magpie"]);
        fs::remove_dir_all(&t).unwrap();
    }
}
