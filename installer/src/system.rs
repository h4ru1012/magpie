//! The parts of Windows an installer touches: running programs, shortcuts, the installed-apps list.
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::{Duration, Instant};

use windows::Win32::Foundation::{CloseHandle, ERROR_ALREADY_EXISTS, GetLastError, HWND, LPARAM, WAIT_ABANDONED, WAIT_OBJECT_0, WPARAM};
use windows::Win32::Globalization::GetUserDefaultUILanguage;
use windows::Win32::System::ApplicationInstallationAndServicing::MsiEnumRelatedProductsW;
use windows::Win32::System::Com::{CLSCTX_INPROC_SERVER, COINIT_APARTMENTTHREADED, CoCreateInstance, CoInitializeEx, IPersistFile};
use windows::Win32::System::Diagnostics::ToolHelp::{CreateToolhelp32Snapshot, PROCESSENTRY32W, Process32FirstW, Process32NextW, TH32CS_SNAPPROCESS};
use windows::Win32::System::Threading::{CreateMutexW, OpenProcess, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION, PROCESS_SYNCHRONIZE, QueryFullProcessImageNameW, WaitForSingleObject};
use windows::Win32::UI::Shell::{FOLDERID_Desktop, FOLDERID_Programs, IShellLinkW, KF_FLAG_DEFAULT, SHGetKnownFolderPath, ShellLink};
use windows::Win32::UI::WindowsAndMessaging::{EnumWindows, GetWindowThreadProcessId, IsWindowVisible, PostMessageW, WM_CLOSE};
use windows::core::{BOOL, HSTRING, Interface, PWSTR, w};
use winreg::RegKey;
use winreg::enums::HKEY_CURRENT_USER;

const UNINSTALL: &str = r"Software\Microsoft\Windows\CurrentVersion\Uninstall";
const NO_WINDOW: u32 = 0x0800_0000;
pub const EXE: &str = "Magpie.exe";

/// False when another setup or uninstall is still at work after `limit`. Held until this process ends.
pub fn only_one(limit: Duration) -> bool {
    unsafe {
        let Ok(m) = CreateMutexW(None, true, w!(r"Local\MagpieSetup")) else { return false };
        if GetLastError() != ERROR_ALREADY_EXISTS {
            return true;
        }
        // Abandoned: the other one ended, which is how it always lets go.
        let mine = matches!(WaitForSingleObject(m, limit.as_millis() as u32), WAIT_OBJECT_0 | WAIT_ABANDONED);
        if !mine {
            let _ = CloseHandle(m);
        }
        mine
    }
}

pub fn korean() -> bool {
    unsafe { GetUserDefaultUILanguage() & 0x3ff == 0x12 }
}

pub fn app_name() -> &'static str {
    if korean() { "까치" } else { "Magpie" }
}

fn local() -> PathBuf {
    PathBuf::from(std::env::var_os("LOCALAPPDATA").expect("LOCALAPPDATA"))
}

/// Settings, logins and the download tools. Kept apart from the program itself.
pub fn data_dir() -> PathBuf {
    local().join("Magpie")
}

pub fn default_dir() -> PathBuf {
    installed().map(|(dir, _)| dir).unwrap_or_else(|| local().join(r"Programs\Magpie"))
}

/// Folder and version of the copy this installer put here before.
pub fn installed() -> Option<(PathBuf, String)> {
    let k = RegKey::predef(HKEY_CURRENT_USER).open_subkey(format!(r"{UNINSTALL}\Magpie")).ok()?;
    let dir: String = k.get_value("InstallLocation").ok()?;
    let version: String = k.get_value("DisplayVersion").ok()?;
    let dir = PathBuf::from(dir);
    dir.join(EXE).is_file().then_some((dir, version))
}

pub fn register(dir: &Path, version: &str, size: u64) -> std::io::Result<()> {
    let (k, _) = RegKey::predef(HKEY_CURRENT_USER).create_subkey(format!(r"{UNINSTALL}\Magpie"))?;
    let un = dir.join("uninstall.exe");
    k.set_value("DisplayName", &app_name())?;
    k.set_value("DisplayVersion", &version)?;
    k.set_value("Publisher", &"h4ru")?;
    k.set_value("InstallLocation", &dir.display().to_string())?;
    k.set_value("DisplayIcon", &dir.join(EXE).display().to_string())?;
    k.set_value("UninstallString", &format!("\"{}\"", un.display()))?;
    k.set_value("QuietUninstallString", &format!("\"{}\" --silent", un.display()))?;
    k.set_value("EstimatedSize", &((size / 1024) as u32))?;
    k.set_value("NoModify", &1u32)?;
    k.set_value("NoRepair", &1u32)?;
    Ok(())
}

pub fn unregister() {
    let _ = RegKey::predef(HKEY_CURRENT_USER).delete_subkey_all(format!(r"{UNINSTALL}\Magpie"));
}

/// 0.3.0 was an MSI with this upgrade code.
pub const OLD_MSI: &str = "{7C0F3A52-5D0E-4B1E-9A57-3F6C1B8E2D41}";
/// Everything the app itself writes into its data folder.
pub const DATA: [&str; 12] = ["tools", "cookies", "work", "web", "updates", "settings.properties", "settings.properties.part", "login.log", "history.json", "history.json.part", "instance.json", "extension"];

/// Product codes of the installed MSI versions.
pub fn old_msi(upgrade: &str) -> Vec<String> {
    let mut out = vec![];
    loop {
        let mut code = [0u16; 39];
        if unsafe { MsiEnumRelatedProductsW(&HSTRING::from(upgrade), None, out.len() as u32, PWSTR(code.as_mut_ptr())) } != 0 {
            return out;
        }
        out.push(String::from_utf16_lossy(&code[..38]));
    }
}

/// Removes the MSI version. It lived in the data folder and wipes that whole folder when it
/// goes, so the data waits next to it meanwhile.
pub fn remove_msi(code: &str, data: &Path) -> std::io::Result<()> {
    let keep = data.with_file_name("Magpie.keep");
    move_data(data, &keep)?;
    let done = Command::new("msiexec").args(["/x", code, "/qn", "/norestart"]).creation_flags(NO_WINDOW).status();
    move_data(&keep, data)?;
    let _ = std::fs::remove_dir(&keep);
    match done?.code() {
        Some(0 | 3010) => Ok(()), // 3010: done, some file goes at the next restart
        c => Err(std::io::Error::other(format!("msiexec {c:?}"))),
    }
}

/// Also finishes the way back when a run was cut short: what is already there is left alone.
pub fn move_data(from: &Path, to: &Path) -> std::io::Result<()> {
    for n in DATA {
        if from.join(n).exists() && !to.join(n).exists() {
            std::fs::create_dir_all(to)?;
            std::fs::rename(from.join(n), to.join(n))?;
        }
    }
    Ok(())
}

fn folder(id: &windows::core::GUID) -> Option<PathBuf> {
    unsafe {
        let p = SHGetKnownFolderPath(id, KF_FLAG_DEFAULT, None).ok()?;
        let s = p.to_string().ok();
        windows::Win32::System::Com::CoTaskMemFree(Some(p.0 as _));
        s.map(PathBuf::from)
    }
}

fn shortcuts() -> Vec<PathBuf> {
    // Both names: the display language may have changed since the install.
    [&FOLDERID_Programs, &FOLDERID_Desktop].into_iter().filter_map(folder).flat_map(|d| [d.join("까치.lnk"), d.join("Magpie.lnk")]).collect()
}

pub fn has_desktop_shortcut() -> bool {
    folder(&FOLDERID_Desktop).is_some_and(|d| d.join("까치.lnk").exists() || d.join("Magpie.lnk").exists())
}

pub fn make_shortcuts(dir: &Path, desktop: bool) -> Result<(), String> {
    remove_shortcuts();
    let mut to = vec![folder(&FOLDERID_Programs)];
    if desktop {
        to.push(folder(&FOLDERID_Desktop));
    }
    for d in to.into_iter().flatten() {
        shortcut(dir, &d.join(format!("{}.lnk", app_name()))).map_err(|e| e.to_string())?;
    }
    Ok(())
}

fn shortcut(dir: &Path, lnk: &Path) -> windows::core::Result<()> {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
        let link: IShellLinkW = CoCreateInstance(&ShellLink, None, CLSCTX_INPROC_SERVER)?;
        link.SetPath(&HSTRING::from(dir.join(EXE).as_path()))?;
        link.SetWorkingDirectory(&HSTRING::from(dir))?;
        link.cast::<IPersistFile>()?.Save(&HSTRING::from(lnk), true)
    }
}

pub fn remove_shortcuts() {
    for s in shortcuts() {
        let _ = std::fs::remove_file(s);
    }
}

/// Programs running out of one of these folders.
pub fn running(dirs: &[PathBuf]) -> Vec<u32> {
    let low = |p: &Path| p.display().to_string().to_lowercase();
    let dirs: Vec<String> = dirs.iter().map(|d| low(d) + "\\").collect();
    let me = std::process::id();
    let mut out = vec![];
    unsafe {
        let Ok(snap) = CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS, 0) else { return out };
        let mut e = PROCESSENTRY32W { dwSize: size_of::<PROCESSENTRY32W>() as u32, ..Default::default() };
        let mut more = Process32FirstW(snap, &mut e).is_ok();
        while more {
            let pid = e.th32ProcessID;
            if pid != me && pid != 0 && let Ok(h) = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid) {
                let mut buf = [0u16; 1024];
                let mut n = buf.len() as u32;
                if QueryFullProcessImageNameW(h, PROCESS_NAME_WIN32, PWSTR(buf.as_mut_ptr()), &mut n).is_ok() {
                    let path = String::from_utf16_lossy(&buf[..n as usize]).to_lowercase();
                    if dirs.iter().any(|d| path.starts_with(d.as_str())) {
                        out.push(pid);
                    }
                }
                let _ = CloseHandle(h);
            }
            more = Process32NextW(snap, &mut e).is_ok();
        }
        let _ = CloseHandle(snap);
    }
    out
}

pub fn wait(pid: u32, limit: Duration) -> bool {
    unsafe {
        let Ok(h) = OpenProcess(PROCESS_SYNCHRONIZE, false, pid) else { return true };
        let r = WaitForSingleObject(h, limit.as_millis() as u32);
        let _ = CloseHandle(h);
        r == WAIT_OBJECT_0
    }
}

unsafe extern "system" fn close_window(w: HWND, pids: LPARAM) -> BOOL {
    unsafe {
        let pids = &*(pids.0 as *const Vec<u32>);
        let mut pid = 0;
        GetWindowThreadProcessId(w, Some(&mut pid));
        if pids.contains(&pid) && IsWindowVisible(w).as_bool() {
            let _ = PostMessageW(Some(w), WM_CLOSE, WPARAM(0), LPARAM(0));
        }
    }
    true.into()
}

/// Asks the app itself to end. With its tray icon on, closing the window would only hide it.
fn ask_to_quit() -> Option<()> {
    use std::io::{Read, Write};
    let text = std::fs::read_to_string(data_dir().join("instance.json")).ok()?;
    let after = |key: &str| text.split_once(&format!("\"{key}\":")).map(|(_, v)| v.trim_start());
    let port: u16 = after("port")?.split(|c: char| !c.is_ascii_digit()).next()?.parse().ok()?;
    let token = after("token")?.strip_prefix('"')?.split('"').next()?;
    let limit = Duration::from_secs(1);
    let mut s = std::net::TcpStream::connect_timeout(&([127, 0, 0, 1], port).into(), limit).ok()?;
    s.set_read_timeout(Some(limit)).ok()?;
    write!(s, "POST /quit HTTP/1.1\r\nHost: 127.0.0.1\r\nX-Magpie: {token}\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").ok()?;
    s.read(&mut [0u8; 64]).ok()?;
    Some(())
}

/// Asks the app and its windows to close and waits for the programs to end.
pub fn close(dirs: &[PathBuf], limit: Duration) -> bool {
    let end = Instant::now() + limit;
    loop {
        let pids = running(dirs);
        if pids.is_empty() {
            return true;
        }
        if Instant::now() > end {
            return false;
        }
        ask_to_quit();
        // Again each time: an app that was still starting shows its window late.
        unsafe {
            let _ = EnumWindows(Some(close_window), LPARAM(&pids as *const Vec<u32> as isize));
        }
        std::thread::sleep(Duration::from_millis(300));
    }
}

pub fn start(exe: &Path) {
    let _ = Command::new(exe).current_dir(exe.parent().unwrap()).spawn();
}

/// A running program cannot delete itself, so a hidden prompt does it a moment later.
pub fn delete_me_later() {
    if let Ok(me) = std::env::current_exe() {
        let _ = Command::new("cmd").raw_arg(format!("/c ping -n 3 127.0.0.1 >nul & del \"{}\"", me.display())).creation_flags(NO_WINDOW).spawn();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Needs a throwaway MSI installed: TEST_MSI_UPGRADE and TEST_MSI_DATA (its folder).
    #[test]
    #[ignore]
    fn msi_goes_and_data_stays() {
        let upgrade = std::env::var("TEST_MSI_UPGRADE").unwrap();
        let data = PathBuf::from(std::env::var("TEST_MSI_DATA").unwrap());
        assert_ne!(upgrade, OLD_MSI);
        assert!(data.join("app").is_dir());
        std::fs::create_dir_all(data.join("tools")).unwrap();
        std::fs::write(data.join(r"tools\yt-dlp.exe"), "tool").unwrap();
        std::fs::write(data.join("settings.properties"), "saveDir=x").unwrap();
        let found = old_msi(&upgrade);
        assert_eq!(found.len(), 1);
        remove_msi(&found[0], &data).unwrap();
        assert!(old_msi(&upgrade).is_empty());
        assert!(!data.join("app").exists());
        assert_eq!(std::fs::read_to_string(data.join(r"tools\yt-dlp.exe")).unwrap(), "tool");
        assert_eq!(std::fs::read_to_string(data.join("settings.properties")).unwrap(), "saveDir=x");
        assert!(!data.with_file_name("Magpie.keep").exists());
    }

    /// Needs the app running with a LOCALAPPDATA of its own, which this test gets too.
    #[test]
    #[ignore]
    fn the_app_ends_when_asked() {
        ask_to_quit().unwrap();
    }

    /// Writes and removes the entry in the installed-apps list: not on a PC that has Magpie.
    #[test]
    #[ignore]
    fn shortcut_and_app_list() {
        assert!(installed().is_none());
        let dir = std::env::temp_dir().join("magpie test 까치");
        std::fs::create_dir_all(&dir).unwrap();
        std::fs::write(dir.join(EXE), "x").unwrap();
        shortcut(&dir, &dir.join("까치.lnk")).unwrap();
        register(&dir, "1.2.3", 5 << 20).unwrap();
        assert_eq!(installed(), Some((dir.clone(), "1.2.3".into())));
        unregister();
        assert!(installed().is_none());
    }
}
