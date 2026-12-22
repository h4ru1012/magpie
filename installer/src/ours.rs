//! What the app's folder holds of ours. Anything else in there is the user's and is never deleted.
//! `pack` refuses to build a setup program that brings something not listed here.
pub const OURS: [&str; 5] = ["Magpie.exe", "Magpie.ico", "uninstall.exe", "app", "runtime"];

pub fn ours(name: &std::ffi::OsStr) -> bool {
    OURS.iter().any(|o| name.eq_ignore_ascii_case(o))
}
