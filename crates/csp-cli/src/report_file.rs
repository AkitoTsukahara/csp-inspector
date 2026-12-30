use std::{
    fs::{self, File, OpenOptions},
    io::{self, Write},
    path::{Path, PathBuf},
    sync::atomic::{AtomicU64, Ordering},
};

static NEXT_REPORT: AtomicU64 = AtomicU64::new(0);

/// Saves a complete report without replacing an existing file. The destination filesystem
/// must support hard links. Readers of the final name only see the completed report.
pub fn save_new_report(destination: &Path, report: &[u8]) -> io::Result<()> {
    if destination.file_name().is_none() {
        return Err(io::Error::new(
            io::ErrorKind::InvalidInput,
            "missing report filename",
        ));
    }
    let directory = destination
        .parent()
        .filter(|path| !path.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));
    let (staged, mut file) = StagedReport::create(directory)?;
    file.write_all(report)?;
    file.sync_all()?;
    drop(file);
    fs::hard_link(&staged.0, destination)
}

struct StagedReport(PathBuf);

impl StagedReport {
    fn create(directory: &Path) -> io::Result<(Self, File)> {
        let mut options = OpenOptions::new();
        options.write(true).create_new(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            options.mode(0o600);
        }
        for _ in 0..8 {
            let serial = NEXT_REPORT.fetch_add(1, Ordering::Relaxed);
            let path = directory.join(format!(".csp-report-{}-{serial}.tmp", std::process::id()));
            match options.open(&path) {
                Ok(file) => return Ok((Self(path), file)),
                Err(error) if error.kind() == io::ErrorKind::AlreadyExists => {}
                Err(error) => return Err(error),
            }
        }
        Err(io::Error::new(
            io::ErrorKind::AlreadyExists,
            "cannot stage report",
        ))
    }
}

impl Drop for StagedReport {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.0);
    }
}
