//! The app travels at the end of the setup program:
//! `[program][tar.zst][version][version length u32][unpacked size u64][packed size u64]["MAGPIE01"]`.
//! The installed `uninstall.exe` is the same program without that part.
use std::fs::File;
use std::io::{self, Read, Seek, SeekFrom, Write};
use std::path::Path;

pub const MAGIC: &[u8; 8] = b"MAGPIE01";
const TAIL: u64 = 28;

pub struct Payload {
    pub version: String,
    pub unpacked: u64,
    start: u64,
    packed: u64,
}

pub fn find(exe: &Path) -> io::Result<Option<Payload>> {
    let mut f = File::open(exe)?;
    let len = f.metadata()?.len();
    if len < TAIL {
        return Ok(None);
    }
    f.seek(SeekFrom::Start(len - TAIL))?;
    let mut t = [0u8; TAIL as usize];
    f.read_exact(&mut t)?;
    if &t[20..] != MAGIC {
        return Ok(None);
    }
    let vlen = u32::from_le_bytes(t[0..4].try_into().unwrap()) as u64;
    let unpacked = u64::from_le_bytes(t[4..12].try_into().unwrap());
    let packed = u64::from_le_bytes(t[12..20].try_into().unwrap());
    let start = len
        .checked_sub(TAIL + vlen)
        .and_then(|x| x.checked_sub(packed))
        .ok_or_else(|| io::Error::other("damaged setup file"))?;
    f.seek(SeekFrom::Start(start + packed))?;
    let mut v = vec![0u8; vlen as usize];
    f.read_exact(&mut v)?;
    let version = String::from_utf8(v).map_err(io::Error::other)?;
    Ok(Some(Payload { version, unpacked, start, packed }))
}

struct Counting<'a, R> {
    inner: R,
    done: u64,
    total: u64,
    progress: &'a dyn Fn(f32),
}

impl<R: Read> Read for Counting<'_, R> {
    fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
        let n = self.inner.read(buf)?;
        self.done += n as u64;
        (self.progress)(self.done as f32 / self.total.max(1) as f32);
        Ok(n)
    }
}

impl Payload {
    /// Unpacks into `dir`. zstd's own checksum catches a damaged download.
    pub fn extract(&self, exe: &Path, dir: &Path, progress: &dyn Fn(f32)) -> io::Result<()> {
        let mut f = File::open(exe)?;
        f.seek(SeekFrom::Start(self.start))?;
        let counted = Counting { inner: f.take(self.packed), done: 0, total: self.packed, progress };
        let mut tar = tar::Archive::new(zstd::Decoder::new(counted)?);
        tar.unpack(dir)
    }

    /// This program without the app: what stays behind as the uninstaller.
    pub fn copy_program(&self, exe: &Path, to: &Path) -> io::Result<()> {
        let mut out = File::create(to)?;
        io::copy(&mut File::open(exe)?.take(self.start), &mut out)?;
        out.flush()
    }
}
