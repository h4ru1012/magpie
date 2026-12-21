//! The parts of Windows an installer touches: running programs, shortcuts, the installed-apps list.
use std::os::windows::process::CommandExt;
use std::path::{Path, PathBuf};
use std::process::Command;
use std::time::{Duration, Instant};

use windows::Win32::Foundation::{CloseHandle, HWND, LPARAM, WAIT_OBJECT_0, WPARAM};
use windows::Win32::Globalization::GetUserDefaultUILanguage;
use windows::Win32::System::Com::{CLSCTX_INPROC_SERVER, COINIT_APARTMENTTHREADED, CoCreateInstance, CoInitializeEx, IPersistFile};
use windows::Win32::System::Diagnostics::ToolHelp::{CreateToolhelp32Snapshot, PROCESSENTRY32W, Process32FirstW, Process32NextW, TH32CS_SNAPPROCESS};
use windows::Win32::System::Threading::{OpenProcess, PROCESS_NAME_WIN32, PROCESS_QUERY_LIMITED_INFORMATION, PROCESS_SYNCHRONIZE, QueryFullProcessImageNameW, WaitForSingleObject};
use windows::Win32::UI::Shell::{FOLDERID_Desktop, FOLDERID_Programs, IShellLinkW, KF_FLAG_DEFAULT, SHGetKnownFolderPath, ShellLink};
use windows::Win32::UI::WindowsAndMessaging::{EnumWindows, GetWindowThreadProcessId, IsWindowVisible, PostMessageW, WM_CLOSE};
use windows::core::{BOOL, HSTRING, Interface, PWSTR};
use winreg::RegKey;
use winreg::enums::{HKEY_CURRENT_USER, KEY_READ};

const UNINSTALL: &str = r"Software\Microsoft\Windows\CurrentVersion\Uninstall";
const NO_WINDOW: u32 = 0x0800_0000;
pub const EXE: &str = "Magpie.exe";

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

/// 0.3.0 was an MSI, which put the program into the data folder. Returns its product codes.
pub fn old_msi() -> Vec<String> {
    let Ok(root) = RegKey::predef(HKEY_CURRENT_USER).open_subkey_with_flags(UNINSTALL, KEY_READ) else { return vec![] };
    root.enum_keys()
        .flatten()
        .filter(|name| name.starts_with('{') && name.ends_with('}'))
        .filter(|name| {
            root.open_subkey(name).is_ok_and(|k| {
                let text = |v: &str| k.get_value::<String, _>(v).unwrap_or_default();
                text("DisplayName") == "Magpie" && text("Publisher") == "h4ru" && k.get_value::<u32, _>("WindowsInstaller").is_ok_and(|v| v == 1)
            })
        })
        .collect()
}

pub fn remove_msi(code: &str) -> Result<(), String> {
    let s = Command::new("msiexec").args(["/x", code, "/qn", "/norestart"]).creation_flags(NO_WINDOW).status().map_err(|e| e.to_string())?;
    if s.success() { Ok(()) } else { Err(format!("msiexec {s}")) }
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
    unsafe {
        let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
        for d in to.into_iter().flatten() {
            (|| -> windows::core::Result<()> {
                let link: IShellLinkW = CoCreateInstance(&ShellLink, None, CLSCTX_INPROC_SERVER)?;
                link.SetPath(&HSTRING::from(dir.join(EXE).as_path()))?;
                link.SetWorkingDirectory(&HSTRING::from(dir))?;
                link.cast::<IPersistFile>()?.Save(&HSTRING::from(d.join(format!("{}.lnk", app_name())).as_path()), true)
            })()
            .map_err(|e| e.to_string())?;
        }
    }
    Ok(())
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

/// Asks the windows to close, the same as clicking their X, and waits for the programs to end.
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
