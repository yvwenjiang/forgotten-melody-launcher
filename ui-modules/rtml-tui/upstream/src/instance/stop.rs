// ========================================================================
//                     项目许可说明 / License Notice
// ========================================================================
//
// 本项目 RustedTuiMcLauncher (RTML) 基于 rmcl 项目开发。
// Original code derived from rmcl (https://github.com/objz/rmcl).
//
// This is a modified version of rmcl. Modifications made in 2026 by RTML Contributors.
//
// Copyright (C) 2024-2026 objz (rmcl original author)
// Copyright (C) 2026 RTML Contributors
//
// 本项目包含 rmcl 的原始代码以及 RTML 的新增功能。
// This project contains original code from rmcl and additional features by RTML.
//
// 所有代码均采用 GPL-3.0 许可证授权。
// All code is licensed under the GNU General Public License v3.0.
//
// 部分代码还参考/移植自 BonNext (https://github.com/anomalyco/BonNextMinecraftLauncher-Rust)。
// Additional code referenced/ported from BonNext (https://github.com/anomalyco/BonNextMinecraftLauncher-Rust).
//
// Copyright (C) 2024-2026 anomalyco (BonNext author)
//
// The Terracotta online multiplayer (陶瓦联机) feature is modeled after
// HMCL (Hello Minecraft! Launcher, https://github.com/HMCL-dev/HMCL),
// Copyright (C) 2025 huangyuhui and contributors.
//
// ========================================================================


// cross-process stop support. the kill channel in running.rs only reaches a
// game while its launcher process is still alive, so launch() also persists
// the game pid to <instance>/instance.pid. stop reads that back and signals
// the process directly, which works whether the launcher is still running
// (TUI or `rtml instance launch`) or was killed while the game survived.

use std::path::Path;
use std::time::Duration;

use thiserror::Error;

const PID_FILE: &str = "instance.pid";
// how long to wait after SIGTERM for a graceful JVM shutdown (world saves,
// shutdown hooks) before escalating to SIGKILL
const TERM_GRACE: Duration = Duration::from_secs(15);
const KILL_GRACE: Duration = Duration::from_secs(5);
const POLL_INTERVAL: Duration = Duration::from_millis(200);

#[derive(Debug, Error)]
pub enum StopError {
    #[error("Instance '{0}' is not running")]
    NotRunning(String),
    #[error("IO error: {0}")]
    Io(#[from] std::io::Error),
    #[error("Failed to stop instance '{0}': {1}")]
    Failed(String, String),
}

/// Records the game pid for `name` so a separate process can stop it later.
/// Written by launch() right after the child spawns.
pub fn write_pid_file(instances_dir: &Path, name: &str, pid: u32) -> std::io::Result<()> {
    std::fs::write(instances_dir.join(name).join(PID_FILE), pid.to_string())
}

/// Drops the pid record. Safe to call when no record exists.
pub fn remove_pid_file(instances_dir: &Path, name: &str) {
    let _ = std::fs::remove_file(instances_dir.join(name).join(PID_FILE));
}

/// True when any instance has a live game process, based on the pid files
/// launch() wrote. Unlike the in-process `running_instance_pid()` map, this
/// works from a separate process - the CLI online command runs standalone.
/// Returns the name of the first running instance found.
pub fn any_instance_running(instances_dir: &Path) -> Option<String> {
    for entry in std::fs::read_dir(instances_dir).ok()?.flatten() {
        let name = entry.file_name().to_string_lossy().into_owned();
        let Ok(contents) = std::fs::read_to_string(entry.path().join(PID_FILE)) else {
            continue;
        };
        let Ok(pid) = contents.trim().parse::<u32>() else {
            continue;
        };
        if is_instance_process(pid, instances_dir, &name) {
            return Some(name);
        }
    }
    None
}

/// Stops the game process for `name` and returns its pid. Works from a
/// separate process than the one that launched the game: the pid recorded by
/// launch() is signaled directly, with a graceful SIGTERM and a SIGKILL
/// escalation if the JVM does not shut down in time. Returns NotRunning when
/// the instance has no live game process.
pub async fn stop_instance(instances_dir: &Path, name: &str) -> Result<u32, StopError> {
    let pid_path = instances_dir.join(name).join(PID_FILE);
    let pid = match std::fs::read_to_string(&pid_path) {
        Ok(contents) => match contents.trim().parse::<u32>() {
            Ok(pid) => pid,
            Err(_) => {
                // corrupt pid file; drop it and report not-running
                tracing::warn!("[{}] Discarding corrupt pid file {}", name, pid_path.display());
                remove_pid_file(instances_dir, name);
                return Err(StopError::NotRunning(name.to_string()));
            }
        },
        Err(_) => return Err(StopError::NotRunning(name.to_string())),
    };

    // a pid file outlives its process only when the launcher died mid-game.
    // treat it as stale (and drop it) unless a live process actually belongs
    // to this instance.
    if !is_instance_process(pid, instances_dir, name) {
        tracing::debug!(
            "[{}] Pid file {} is stale (pid {} not alive), dropping it",
            name,
            pid_path.display(),
            pid
        );
        remove_pid_file(instances_dir, name);
        return Err(StopError::NotRunning(name.to_string()));
    }

    tracing::info!("[{}] Stopping game process {}", name, pid);
    if let Err(e) = send_signal(pid, true) {
        // the process may have exited between the liveness check and the
        // signal; only report a failure if it is still alive
        if is_instance_process(pid, instances_dir, name) {
            return Err(StopError::Failed(name.to_string(), e.to_string()));
        }
    }

    if !wait_for_exit(pid, TERM_GRACE).await {
        tracing::warn!(
            "[{}] Process {} ignored SIGTERM, sending SIGKILL",
            name,
            pid
        );
        send_signal(pid, false).map_err(|e| StopError::Failed(name.to_string(), e.to_string()))?;
        if !wait_for_exit(pid, KILL_GRACE).await {
            return Err(StopError::Failed(
                name.to_string(),
                format!("process {} did not exit after SIGKILL", pid),
            ));
        }
    }

    remove_pid_file(instances_dir, name);
    Ok(pid)
}

// true when a live process for `pid` is the game of this instance. on linux
// the game's working directory is <instance>/.minecraft and /proc exposes
// that, which guards against pid reuse by an unrelated process after a
// crashed launcher left a stale pid file behind. elsewhere liveness is all
// we can cheaply check.
fn is_instance_process(pid: u32, instances_dir: &Path, name: &str) -> bool {
    if !process_alive(pid) {
        return false;
    }
    #[cfg(target_os = "linux")]
    {
        let expected_cwd = instances_dir.join(name).join(".minecraft");
        std::fs::read_link(format!("/proc/{pid}/cwd"))
            .map(|cwd| cwd == expected_cwd)
            .unwrap_or(false)
    }
    #[cfg(not(target_os = "linux"))]
    {
        let _ = (instances_dir, name);
        true
    }
}

async fn wait_for_exit(pid: u32, timeout: Duration) -> bool {
    let deadline = tokio::time::Instant::now() + timeout;
    loop {
        if !process_alive(pid) {
            return true;
        }
        if tokio::time::Instant::now() >= deadline {
            return false;
        }
        tokio::time::sleep(POLL_INTERVAL).await;
    }
}

#[cfg(unix)]
fn process_alive(pid: u32) -> bool {
    // kill -0 reports existence; on linux a zombie also responds to it, so
    // additionally reject the 'Z' state from /proc/<pid>/stat — a zombie is
    // an exited game that the launcher has not reaped yet
    let exists = std::process::Command::new("kill")
        .arg("-0")
        .arg(pid.to_string())
        .status()
        .map(|status| status.success())
        .unwrap_or(false);
    exists && !is_zombie(pid)
}

// /proc/<pid>/stat reads as "pid (comm) S ..."; comm may contain spaces and
// parens, so take everything after the last ')' and read the state char
#[cfg(target_os = "linux")]
fn is_zombie(pid: u32) -> bool {
    std::fs::read_to_string(format!("/proc/{pid}/stat"))
        .ok()
        .and_then(|stat| {
            stat.rsplit_once(')')
                .map(|(_, rest)| rest.trim_start().chars().next())
        })
        .is_some_and(|state| state == Some('Z'))
}

#[cfg(not(target_os = "linux"))]
fn is_zombie(_pid: u32) -> bool {
    false
}

#[cfg(windows)]
fn process_alive(pid: u32) -> bool {
    let filter = format!("PID eq {pid}");
    let output = std::process::Command::new("tasklist")
        .args(["/FI", filter.as_str(), "/NH"])
        .output()
        .ok();
    output
        .map(|out| String::from_utf8_lossy(&out.stdout).contains(&pid.to_string()))
        .unwrap_or(false)
}

#[cfg(unix)]
fn send_signal(pid: u32, graceful: bool) -> std::io::Result<()> {
    let sig = if graceful { "-TERM" } else { "-KILL" };
    let status = std::process::Command::new("kill")
        .arg(sig)
        .arg(pid.to_string())
        .status()?;
    if status.success() {
        Ok(())
    } else {
        Err(std::io::Error::other(format!(
            "kill {sig} {pid} exited with {status}"
        )))
    }
}

#[cfg(windows)]
fn send_signal(pid: u32, graceful: bool) -> std::io::Result<()> {
    let pid_str = pid.to_string();
    let mut args = vec!["/T", "/PID", pid_str.as_str()];
    if !graceful {
        args.insert(0, "/F");
    }
    let status = std::process::Command::new("taskkill").args(&args).status()?;
    if status.success() {
        Ok(())
    } else {
        Err(std::io::Error::other(format!(
            "taskkill {:?} exited with {status}",
            args
        )))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;

    fn write_pid(instances_dir: &Path, name: &str, pid: u32) -> PathBuf {
        let path = instances_dir.join(name).join(PID_FILE);
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        std::fs::write(&path, pid.to_string()).unwrap();
        path
    }

    fn block_on<F: Future>(future: F) -> F::Output {
        tokio::runtime::Builder::new_current_thread()
            .enable_all()
            .build()
            .unwrap()
            .block_on(future)
    }

    #[test]
    fn stop_without_pid_file_is_not_running() {
        let tmp = tempfile::tempdir().unwrap();
        let result = block_on(stop_instance(tmp.path(), "missing"));
        assert!(matches!(result, Err(StopError::NotRunning(_))));
    }

    #[test]
    fn any_instance_running_empty_dir_is_none() {
        let tmp = tempfile::tempdir().unwrap();
        assert!(any_instance_running(tmp.path()).is_none());
    }

    #[test]
    fn any_instance_running_ignores_stale_pid_file() {
        let tmp = tempfile::tempdir().unwrap();
        let name = "stale-instance";
        let mut child = std::process::Command::new("sleep")
            .arg("0")
            .spawn()
            .unwrap();
        let pid = child.id();
        child.wait().unwrap();
        write_pid(tmp.path(), name, pid);
        assert!(
            any_instance_running(tmp.path()).is_none(),
            "an exited process must not count as running"
        );
    }

    #[test]
    fn stop_cleans_up_stale_pid_file() {
        let tmp = tempfile::tempdir().unwrap();
        let name = "stale-instance";
        // spawn a child that exits immediately and reap it
        let mut child = std::process::Command::new("sleep")
            .arg("0")
            .spawn()
            .unwrap();
        let pid = child.id();
        child.wait().unwrap();
        let pid_path = write_pid(tmp.path(), name, pid);

        let result = block_on(stop_instance(tmp.path(), name));
        assert!(matches!(result, Err(StopError::NotRunning(_))));
        assert!(!pid_path.exists(), "stale pid file should be removed");
    }

    #[test]
    fn stop_corrupt_pid_file_is_not_running() {
        let tmp = tempfile::tempdir().unwrap();
        let name = "corrupt-instance";
        let path = tmp.path().join(name).join(PID_FILE);
        std::fs::create_dir_all(path.parent().unwrap()).unwrap();
        std::fs::write(&path, "not-a-pid").unwrap();

        let result = block_on(stop_instance(tmp.path(), name));
        assert!(matches!(result, Err(StopError::NotRunning(_))));
        assert!(!path.exists(), "corrupt pid file should be removed");
    }

    // a zombie responds to kill -0 but must not count as a running game
    #[cfg(target_os = "linux")]
    #[test]
    fn zombie_process_is_not_alive() {
        // spawn a child that exits immediately and leave it unreaped so it
        // lingers as a zombie until this test reaps it
        let mut child = std::process::Command::new("sleep").arg("0").spawn().unwrap();
        let pid = child.id();
        let deadline = std::time::Instant::now() + Duration::from_secs(2);
        while !is_zombie(pid) && std::time::Instant::now() < deadline {
            std::thread::sleep(Duration::from_millis(10));
        }
        assert!(is_zombie(pid), "child should be a zombie by now");
        assert!(!process_alive(pid), "a zombie must not count as alive");
        child.wait().unwrap();
    }

    // spawning a real child is unix-only (no `sleep` on windows)
    #[cfg(unix)]
    #[test]
    fn stop_terminates_live_child_process() {
        let tmp = tempfile::tempdir().unwrap();
        let name = "live-instance";
        // the game's working directory is <instance>/.minecraft; the linux
        // identity check requires the child to match it
        let game_dir = tmp.path().join(name).join(".minecraft");
        std::fs::create_dir_all(&game_dir).unwrap();

        let mut child = std::process::Command::new("sleep")
            .arg("30")
            .current_dir(&game_dir)
            .spawn()
            .unwrap();
        let pid = child.id();
        let pid_path = write_pid(tmp.path(), name, pid);

        // like the launch babysitter, a reaper thread waits on the child so
        // stop() observes its exit instead of a lingering zombie
        let reaper = std::thread::spawn(move || {
            child.wait().expect("child should be waitable")
        });

        let stopped = block_on(stop_instance(tmp.path(), name)).expect("stop should succeed");
        assert_eq!(stopped, pid);

        let status = reaper.join().expect("reaper should finish");
        assert!(!status.success(), "child should have been terminated");
        assert!(!pid_path.exists(), "pid file should be removed after stop");
    }
}
