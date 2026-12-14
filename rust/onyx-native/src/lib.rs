use jni::objects::{JClass, JDoubleArray, JIntArray, JString};
use jni::sys::{jdouble, jdoubleArray, jint, jstring};
use jni::JNIEnv;
use std::collections::HashMap;
use std::fs::File;
use std::io::{BufRead, BufReader, Error};
use std::os::unix::io::{AsRawFd, RawFd};
use std::ptr;
use std::sync::{Arc, Mutex, OnceLock};
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

const ERR_PREFIX: &str = "__ONYX_DIRECT_ERR__:";
const NO_MATCHING_COUNTER: &str = "no matching layer frame counter in SurfaceFlinger dump";
// Keep the same frame validity boundary as the Java calculators.
const MIN_VALID_INTERVAL_MS: f64 = 0.001;
const RECORDING_GAP_THRESHOLD_MS: f64 = 10_000.0;
const HITCH_MULTIPLIER: f64 = 1.5;
const JANK_MULTIPLIER: f64 = 1.5;
const BIG_JANK_MULTIPLIER: f64 = 3.0;
const MIN_PERCENTILE_FRAME_COUNT: f64 = 10.0;
const MAX_CACHED_FDS: usize = 64;

// ============================================================================
// Persistent-FD sysfs & /proc/stat cache
// ============================================================================

// Reopen periodically even when an old descriptor still reads successfully:
// a hotplug or driver rebind can replace a node at the same path.
const FD_MAX_AGE: Duration = Duration::from_secs(5);

struct CachedFd {
    file: File,
    opened_at: Instant,
    // Serialize reads of the SAME open file (including procfs seq_file state).
    // Unrelated paths do not share this lock.
    read_lock: Mutex<()>,
    unseekable: AtomicBool,
}

struct FdSlot {
    entry: Arc<CachedFd>,
    last_used: Instant,
}

struct FdCache {
    fds: HashMap<String, FdSlot>,
    generation: u64,
}

impl FdCache {
    fn new() -> Self {
        Self { fds: HashMap::with_capacity(32), generation: 0 }
    }

    fn clear(&mut self) {
        self.fds.clear();
        self.generation = self.generation.wrapping_add(1);
    }

    fn lookup(&mut self, path: &str, now: Instant) -> Option<Arc<CachedFd>> {
        if let Some(slot) = self.fds.get_mut(path) {
            if now.saturating_duration_since(slot.entry.opened_at) < FD_MAX_AGE {
                slot.last_used = now;
                return Some(Arc::clone(&slot.entry));
            }
        }
        self.fds.remove(path);
        None
    }

    fn insert(&mut self, path: &str, entry: Arc<CachedFd>, now: Instant) {
        if self.fds.len() >= MAX_CACHED_FDS {
            if let Some(oldest) = self.fds.iter().min_by_key(|(_, slot)| slot.last_used)
                .map(|(key, _)| key.clone()) {
                self.fds.remove(&oldest);
            }
        }
        self.fds.insert(path.to_owned(), FdSlot { entry, last_used: now });
    }

    fn evict_if_same(&mut self, path: &str, entry: &Arc<CachedFd>) {
        // An old failing read must not evict a newer replacement.
        if self.fds.get(path).map_or(false, |slot| Arc::ptr_eq(&slot.entry, entry)) {
            self.fds.remove(path);
        }
    }
}

fn fd_cache() -> &'static Mutex<FdCache> {
    static CACHE: OnceLock<Mutex<FdCache>> = OnceLock::new();
    CACHE.get_or_init(|| Mutex::new(FdCache::new()))
}

fn get_cached_fd(path: &str) -> Option<Arc<CachedFd>> {
    let generation = {
        let mut cache = fd_cache().lock().unwrap_or_else(|e| e.into_inner());
        if let Some(entry) = cache.lookup(path, Instant::now()) { return Some(entry); }
        cache.generation
    };
    // File::open is read-only and owns the descriptor (CLOEXEC on Unix).
    // Do not hold the global cache lock during an open or a read.
    let entry = Arc::new(CachedFd {
        file: File::open(path).ok()?,
        opened_at: Instant::now(),
        read_lock: Mutex::new(()),
        unseekable: AtomicBool::new(false),
    });
    let mut cache = fd_cache().lock().unwrap_or_else(|e| e.into_inner());
    if cache.generation != generation { return Some(entry); }
    let now = Instant::now();
    if let Some(existing) = cache.lookup(path, now) { return Some(existing); }
    cache.insert(path, Arc::clone(&entry), now);
    Some(entry)
}

fn evict_cached_fd(path: &str, entry: &Arc<CachedFd>) {
    fd_cache().lock().unwrap_or_else(|e| e.into_inner()).evict_if_same(path, entry);
}

fn read_fresh_unseekable(path: &str, first_line: bool, max_bytes: usize) -> Vec<u8> {
    use std::io::Read;
    let Ok(mut file) = File::open(path) else { return Vec::new(); };
    let mut out = Vec::with_capacity(256);
    let mut buf = [0u8; 4096];
    while out.len() < max_bytes {
        let limit = buf.len().min(max_bytes - out.len());
        match file.read(&mut buf[..limit]) {
            Ok(0) => break,
            Ok(n) => {
                if first_line {
                    if let Some(pos) = buf[..n].iter().position(|&b| b == b'\n' || b == b'\r') {
                        out.extend_from_slice(&buf[..pos]);
                        break;
                    }
                }
                out.extend_from_slice(&buf[..n]);
            }
            Err(e) if e.kind() == std::io::ErrorKind::Interrupted => continue,
            Err(_) => { out.clear(); break; }
        }
    }
    out
}

fn pread_entry(entry: &CachedFd, first_line: bool, max_bytes: usize) -> Result<Vec<u8>, i32> {
    let mut buf = [0u8; 4096];
    let mut out = Vec::new();
    let mut offset: libc::off_t = 0;
    while out.len() < max_bytes {
        let limit = buf.len().min(max_bytes - out.len());
        let n = unsafe {
            libc::pread(entry.file.as_raw_fd(), buf.as_mut_ptr() as *mut libc::c_void, limit, offset)
        };
        if n > 0 {
            let n = n as usize;
            if first_line {
                if let Some(pos) = buf[..n].iter().position(|&b| b == b'\n' || b == b'\r') {
                    out.extend_from_slice(&buf[..pos]);
                    return Ok(out);
                }
            }
            out.extend_from_slice(&buf[..n]);
            offset += n as libc::off_t;
            if first_line && n < limit { return Ok(out); }
        } else if n == 0 {
            return Ok(out);
        } else {
            let errno = Error::last_os_error().raw_os_error().unwrap_or(0);
            if errno == libc::EINTR { continue; }
            return Err(errno);
        }
    }
    Ok(out)
}

fn pread_all_cached(path: &str, first_line: bool, max_bytes: usize) -> Vec<u8> {
    if max_bytes == 0 { return Vec::new(); }
    for attempt in 0..2 {
        let Some(entry) = get_cached_fd(path) else { return Vec::new(); };
        let lock = entry.read_lock.lock().unwrap_or_else(|e| e.into_inner());
        if entry.unseekable.load(Ordering::Relaxed) {
            drop(lock);
            return read_fresh_unseekable(path, first_line, max_bytes);
        }
        match pread_entry(&entry, first_line, max_bytes) {
            Ok(bytes) if !bytes.is_empty() || attempt == 1 => return bytes,
            Err(errno) if errno == libc::ESPIPE || errno == libc::EINVAL => {
                // Negative capability cache is bounded and expires with this entry.
                entry.unseekable.store(true, Ordering::Relaxed);
                drop(lock);
                return read_fresh_unseekable(path, first_line, max_bytes);
            }
            _ => {
                // Empty or failed reads can be stale sysfs descriptors after hotplug.
                evict_cached_fd(path, &entry);
                drop(lock);
            }
        }
    }
    Vec::new()
}

fn new_jstring(env: &mut JNIEnv, text: &str) -> jstring {
    env.new_string(text)
        .map(|s| s.into_raw())
        .unwrap_or(ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_onyx_perfmonitor_OnyxNative_readSysfsFirstLine(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jstring {
    if path.is_null() {
        return new_jstring(&mut env, "");
    }
    let path_str: String = match env.get_string(&path) {
        Ok(s) => s.into(),
        Err(_) => return new_jstring(&mut env, ""),
    };
    let bytes = pread_all_cached(&path_str, true, 16 * 1024);
    let text = String::from_utf8_lossy(&bytes);
    new_jstring(&mut env, text.trim())
}

#[no_mangle]
pub extern "system" fn Java_com_onyx_perfmonitor_OnyxNative_readSysfsWhole(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jstring {
    if path.is_null() {
        return new_jstring(&mut env, "");
    }
    let path_str: String = match env.get_string(&path) {
        Ok(s) => s.into(),
        Err(_) => return new_jstring(&mut env, ""),
    };
    let bytes = pread_all_cached(&path_str, false, 64 * 1024);
    let text = String::from_utf8_lossy(&bytes);
    new_jstring(&mut env, &text)
}

#[no_mangle]
pub extern "system" fn Java_com_onyx_perfmonitor_OnyxNative_readProcStatCpuRows(
    mut env: JNIEnv,
    _class: JClass,
) -> jstring {
    let bytes = pread_all_cached("/proc/stat", false, 16 * 1024);
    new_jstring(&mut env, &String::from_utf8_lossy(proc_cpu_rows(&bytes)))
}

fn proc_cpu_rows(bytes: &[u8]) -> &[u8] {
    let mut row = 0usize;
    while row + 3 <= bytes.len() {
        if &bytes[row..row + 3] != b"cpu" { break; }
        let mut end = row + 3;
        while end < bytes.len() && bytes[end] != b'\n' { end += 1; }
        if end == bytes.len() { break; }
        row = end + 1;
    }
    &bytes[..row]
}

mod metric_batch;

#[no_mangle]
pub extern "system" fn Java_com_onyx_perfmonitor_OnyxNative_readMetricBlock(
    mut env: JNIEnv,
    _class: JClass,
    plan: JString,
    cpu: jni::sys::jboolean,
) -> jstring {
    if plan.is_null() { return ptr::null_mut(); }
    let plan: String = match env.get_string(&plan) {
        Ok(value) => value.into(),
        Err(_) => return ptr::null_mut(),
    };
    let result = metric_batch::read_block(&plan, cpu != 0, |path, stat| {
        if stat {
            let mut bytes = pread_all_cached(path, false, 16 * 1024);
            let len = proc_cpu_rows(&bytes).len();
            bytes.truncate(len);
            metric_batch::owned_sensor_text(bytes, false)
        } else {
            let bytes = pread_all_cached(path, true, 16 * 1024);
            metric_batch::owned_sensor_text(bytes, true)
        }
    });
    match result {
        Some(block) => new_jstring(&mut env, &block),
        None => ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_onyx_perfmonitor_OnyxNative_clearSysfsFdCache(
    _env: JNIEnv,
    _class: JClass,
) {
    fd_cache().lock().unwrap_or_else(|e| e.into_inner()).clear();
}

// ============================================================================
// Streaming SurfaceFlinger pipe parsers (zero multi-MB String allocation)
// ============================================================================

enum PipeLineControl {
    Continue,
    Stop,
    Error(String),
}

fn stream_pipe_lines<F>(
    fd: RawFd,
    timeout_ms: i32,
    max_bytes: usize,
    mut on_line: F,
) -> Result<usize, String>
where
    F: FnMut(&str) -> PipeLineControl,
{
    let deadline = Instant::now() + Duration::from_millis(timeout_ms.max(1) as u64);
    let mut scratch = [0u8; 16 * 1024];
    let mut line_buf: Vec<u8> = Vec::with_capacity(512);
    let mut total_bytes = 0usize;
    let mut parsing = true;
    let mut pfd = libc::pollfd {
        fd,
        events: libc::POLLIN,
        revents: 0,
    };

    loop {
        let now = Instant::now();
        if now >= deadline {
            return Err("direct dump pipe timeout".to_owned());
        }
        let rem_ms = (deadline - now).as_millis().min(i32::MAX as u128) as i32;
        pfd.revents = 0;
        let pr = unsafe { libc::poll(&mut pfd, 1, rem_ms.max(1)) };
        if pr < 0 {
            if Error::last_os_error().raw_os_error() == Some(libc::EINTR) {
                continue;
            }
            return Err("direct dump pipe poll error".to_owned());
        }
        if pr == 0 {
            return Err("direct dump pipe timeout".to_owned());
        }
        if (pfd.revents & (libc::POLLIN | libc::POLLHUP)) == 0 {
            return Err(format!("direct dump pipe poll error {}", pfd.revents));
        }

        let n = unsafe { libc::read(fd, scratch.as_mut_ptr() as *mut libc::c_void, scratch.len()) };
        if n < 0 {
            if Error::last_os_error().raw_os_error() == Some(libc::EINTR) {
                continue;
            }
            return Err("direct dump pipe read error".to_owned());
        }
        if n == 0 {
            break;
        }
        let n = n as usize;
        total_bytes += n;
        if total_bytes > max_bytes {
            return Err("direct dump exceeds output limit".to_owned());
        }

        // Once a parser has its answer, drain the remaining dump without parsing.
        // Keep the same deadline and byte budget so a stalled producer stays bounded.
        if !parsing { continue; }
        let mut start = 0usize;
        for i in 0..n {
            if scratch[i] == b'\n' {
                line_buf.extend_from_slice(&scratch[start..i]);
                if line_buf.len() > 256 * 1024 {
                    return Err("direct dump line exceeds limit".to_owned());
                }
                let line = String::from_utf8_lossy(&line_buf);
                let ctrl = on_line(&line);
                line_buf.clear();
                match ctrl {
                    PipeLineControl::Continue => {}
                    PipeLineControl::Stop => {
                        parsing = false;
                        break;
                    }
                    PipeLineControl::Error(e) => return Err(e),
                }
                start = i + 1;
            }
        }
        if parsing && start < n {
            line_buf.extend_from_slice(&scratch[start..n]);
            if line_buf.len() > 256 * 1024 {
                return Err("direct dump line exceeds limit".to_owned());
            }
        }
    }

    if parsing && !line_buf.is_empty() {
        let line = String::from_utf8_lossy(&line_buf);
        if let PipeLineControl::Error(e) = on_line(&line) {
            return Err(e);
        }
    }
    Ok(total_bytes)
}

fn contains_ascii_ci(haystack: &str, needle_lower: &str) -> bool {
    let h = haystack.as_bytes();
    let n = needle_lower.as_bytes();
    if n.is_empty() || h.len() < n.len() {
        return false;
    }
    let first = n[0];
    let limit = h.len() - n.len();
    for i in 0..=limit {
        if h[i].to_ascii_lowercase() != first {
            continue;
        }
        if h[i + 1..i + n.len()]
            .iter()
            .zip(&n[1..])
            .all(|(&a, &b)| a.to_ascii_lowercase() == b)
        {
            return true;
        }
    }
    false
}

fn extract_layer_identity(header: &str) -> String {
    let trimmed = header.trim();
    if let Some(start) = trimmed.find('{') {
        if let Some(rel_end) = trimmed[start + 1..].find(" parentId=") {
            return trimmed[start + 1..start + 1 + rel_end].trim().to_owned();
        }
    }
    trimmed.to_owned()
}

fn extract_frame_digits(line: &str, require_word_boundary: bool) -> Option<u64> {
    let bytes = line.as_bytes();
    let mut pos = 0usize;
    while let Some(rel) = line[pos..].find("frame") {
        let idx = pos + rel;
        if require_word_boundary && idx > 0 {
            let prev = bytes[idx - 1];
            if prev.is_ascii_alphanumeric() || prev == b'_' {
                pos = idx + 5;
                continue;
            }
        }
        let mut i = idx + 5;
        while i < bytes.len() && bytes[i].is_ascii_whitespace() {
            i += 1;
        }
        if i >= bytes.len() || bytes[i] != b'=' {
            pos = idx + 5;
            continue;
        }
        i += 1;
        while i < bytes.len() && bytes[i].is_ascii_whitespace() {
            i += 1;
        }
        let digit_start = i;
        while i < bytes.len() && bytes[i].is_ascii_digit() {
            i += 1;
        }
        if i > digit_start {
            if require_word_boundary && i < bytes.len() {
                let next = bytes[i];
                if next.is_ascii_alphanumeric() || next == b'_' {
                    pos = i;
                    continue;
                }
            }
            if let Ok(val) = line[digit_start..i].parse::<u64>() {
                return Some(val);
            }
        }
        pos = idx + 5;
    }
    None
}

#[no_mangle]
pub extern "system" fn Java_com_onyx_perfmonitor_OnyxNative_parseSfCounterFromFd(
    mut env: JNIEnv,
    _class: JClass,
    fd: jint,
    pkg: JString,
    timeout_ms: jint,
    max_bytes: jint,
) -> jstring {
    if fd < 0 || pkg.is_null() {
        return new_jstring(&mut env, &format!("{ERR_PREFIX}invalid package"));
    }
    let pkg_str: String = match env.get_string(&pkg) {
        Ok(s) => s.into(),
        Err(_) => return new_jstring(&mut env, &format!("{ERR_PREFIX}invalid package")),
    };
    if pkg_str.is_empty() {
        return new_jstring(&mut env, &format!("{ERR_PREFIX}invalid package"));
    }

    // Track up to 3 priority tiers: 0=SurfaceView, 1=VRI-, 2=Layer.
    let mut best: [Option<(String, u64)>; 3] = [None, None, None];
    let mut pending: Vec<(usize, String, u8)> = Vec::with_capacity(4);
    let mut permission_denied = false;
    let mut non_empty = false;

    let res = stream_pipe_lines(fd as RawFd, timeout_ms, max_bytes.max(1) as usize, |line| {
        if !non_empty && !line.trim().is_empty() {
            non_empty = true;
        }
        if !permission_denied && contains_ascii_ci(line, "permission denial") {
            permission_denied = true;
        }

        let is_boundary = line.starts_with("Layer [") || line.starts_with("RequestedLayerState{");
        if is_boundary {
            pending.clear();
        } else if !pending.is_empty() {
            if line.contains("frame=") {
                if let Some(frames) = extract_frame_digits(line, false) {
                    let mut got_tier0 = false;
                    for (tier, header, _) in pending.drain(..) {
                        if best[tier].is_none() {
                            best[tier] = Some((extract_layer_identity(&header), frames));
                            if tier == 0 {
                                got_tier0 = true;
                            }
                        }
                    }
                    if got_tier0 {
                        return PipeLineControl::Stop;
                    }
                }
            }
            pending.retain_mut(|entry| {
                entry.2 = entry.2.saturating_sub(1);
                entry.2 > 0
            });
        }

        if line.contains(&pkg_str)
            && !line.contains("InputSink")
            && !line.contains("leash")
            && !line.contains("Bounds")
        {
            if best[0].is_none() && line.contains("SurfaceView") {
                pending.push((0, line.to_owned(), 11));
            }
            if best[1].is_none() && line.contains("VRI-") {
                pending.push((1, line.to_owned(), 11));
            }
            if best[2].is_none() && line.contains("Layer") {
                pending.push((2, line.to_owned(), 11));
            }
        }
        PipeLineControl::Continue
    });

    match res {
        Err(reason) => new_jstring(&mut env, &format!("{ERR_PREFIX}{reason}")),
        Ok(_) => {
            if let Some((layer, frames)) = best[0]
                .take()
                .or_else(|| best[1].take())
                .or_else(|| best[2].take())
            {
                if layer.is_empty()
                    || layer.len() > 4096
                    || layer.contains('\n')
                    || layer.contains('\r')
                {
                    return new_jstring(
                        &mut env,
                        &format!("{ERR_PREFIX}counter reading exceeds compact reply constraints"),
                    );
                }
                return new_jstring(&mut env, &format!("{frames}\n{layer}"));
            }
            if !non_empty {
                new_jstring(&mut env, &format!("{ERR_PREFIX}empty SurfaceFlinger counter dump"))
            } else if permission_denied {
                new_jstring(
                    &mut env,
                    &format!("{ERR_PREFIX}SurfaceFlinger counter dump permission denied"),
                )
            } else {
                new_jstring(&mut env, &format!("{ERR_PREFIX}{NO_MATCHING_COUNTER}"))
            }
        }
    }
}

fn is_composition_header(trimmed: &str) -> bool {
    let Some(rest) = trimmed.strip_prefix("Composition list") else {
        return false;
    };
    let mut r = rest.trim_start();
    if let Some(after) = r.strip_prefix("(top to bottom)") {
        r = after.trim_start();
    }
    r.is_empty() || r == ":"
}

fn parse_layer_stack_line(trimmed: &str) -> Option<i32> {
    let rest = trimmed.strip_prefix("LayerStack")?.trim_start();
    let rest = rest
        .strip_prefix(':')
        .or_else(|| rest.strip_prefix('='))?
        .trim();
    if rest.is_empty() || !rest.bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    rest.parse::<i32>().ok()
}

fn parse_layer_header(trimmed: &str) -> Option<&str> {
    let rest = trimmed.strip_prefix("Layer")?.trim_start();
    let rest = rest.strip_prefix('[')?;
    let close = rest.find(']')?;
    if close == 0 || !rest[..close].bytes().all(|b| b.is_ascii_digit()) {
        return None;
    }
    let after = &rest[close + 1..];
    if !after.starts_with(char::is_whitespace) {
        return None;
    }
    let name = after.trim();
    if name.is_empty() { None } else { Some(name) }
}

#[no_mangle]
pub extern "system" fn Java_com_onyx_perfmonitor_OnyxNative_parseSfCompositionFromFd(
    mut env: JNIEnv,
    _class: JClass,
    fd: jint,
    target_stack: jint,
    timeout_ms: jint,
    max_bytes: jint,
) -> jstring {
    if fd < 0 || target_stack < 0 {
        return new_jstring(&mut env, &format!("{ERR_PREFIX}invalid layer stack"));
    }

    let mut composition = false;
    let mut in_target = false;
    let mut seen = false;
    let mut current_layer = String::new();
    let mut out = String::with_capacity(2048);

    let res = stream_pipe_lines(fd as RawFd, timeout_ms, max_bytes.max(1) as usize, |line| {
        let trimmed = line.trim();
        if trimmed.is_empty() {
            return PipeLineControl::Continue;
        }
        if !composition {
            if is_composition_header(trimmed) {
                composition = true;
            }
            return PipeLineControl::Continue;
        }
        if trimmed.starts_with("Input list")
            || trimmed.starts_with("Layer hierarchy")
            || trimmed.starts_with("Display identification")
        {
            return PipeLineControl::Stop;
        }
        if trimmed.starts_with("LayerStack") {
            in_target = parse_layer_stack_line(trimmed) == Some(target_stack);
            seen |= in_target;
            current_layer.clear();
            return PipeLineControl::Continue;
        }
        if !in_target {
            return PipeLineControl::Continue;
        }
        if trimmed.starts_with("Layer") {
            current_layer.clear();
            if let Some(name) = parse_layer_header(trimmed) {
                current_layer.push_str(name);
            }
            return PipeLineControl::Continue;
        }
        if !current_layer.is_empty() && trimmed.starts_with("visible reason") {
            if trimmed.contains("buffer=")
                && !current_layer.starts_with("Background")
                && !current_layer.contains("InputSink")
                && !current_layer.contains("leash")
                && !current_layer.starts_with("Bounds")
            {
                if let Some(frame) = extract_frame_digits(trimmed, true) {
                    if out.len() + current_layer.len() + 64 > 64 * 1024 {
                        return PipeLineControl::Error("composition reply too large".to_owned());
                    }
                    out.push_str("Layer [0] ");
                    out.push_str(&current_layer);
                    out.push_str("\nframe=");
                    out.push_str(&frame.to_string());
                    out.push('\n');
                }
            }
            current_layer.clear();
        }
        PipeLineControl::Continue
    });

    match res {
        Err(reason) => new_jstring(&mut env, &format!("{ERR_PREFIX}{reason}")),
        Ok(_) => {
            if !seen {
                new_jstring(&mut env, &format!("{ERR_PREFIX}target composition stack missing"))
            } else {
                new_jstring(&mut env, &out)
            }
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_com_onyx_perfmonitor_OnyxNative_filterSfLayersFromFd(
    mut env: JNIEnv,
    _class: JClass,
    fd: jint,
    timeout_ms: jint,
    max_bytes: jint,
    max_out_bytes: jint,
) -> jstring {
    if fd < 0 {
        return new_jstring(&mut env, &format!("{ERR_PREFIX}invalid pipe fd"));
    }
    let out_cap = max_out_bytes.max(1024) as usize;
    let mut out = String::with_capacity(4096);
    let mut denied_line: Option<String> = None;

    let res = stream_pipe_lines(fd as RawFd, timeout_ms, max_bytes.max(1) as usize, |line| {
        if denied_line.is_none() && contains_ascii_ci(line, "permission denial") {
            denied_line = Some(line.to_owned());
            return PipeLineControl::Stop;
        }
        if contains_ascii_ci(line, "surfaceview")
            || contains_ascii_ci(line, "vri-")
            || line.contains('/')
        {
            if out.len() + line.len() + 1 > out_cap {
                return PipeLineControl::Error("direct layer list exceeds reply limit".to_owned());
            }
            out.push_str(line);
            out.push('\n');
        }
        PipeLineControl::Continue
    });

    match res {
        Err(reason) => new_jstring(&mut env, &format!("{ERR_PREFIX}{reason}")),
        Ok(_) => {
            if let Some(denied) = denied_line {
                new_jstring(&mut env, &denied)
            } else {
                new_jstring(&mut env, &out)
            }
        }
    }
}

// ============================================================================
// Fast CSV quick-summary scanner for Sessions tab cards
// ============================================================================

fn next_csv_field<'a>(line: &'a str, pos: &mut usize) -> Option<&'a str> {
    let bytes = line.as_bytes();
    let len = bytes.len();
    if *pos > len {
        return None;
    }
    if *pos == len {
        *pos = len + 1;
        return Some("");
    }
    if bytes[*pos] == b'"' {
        let start = *pos + 1;
        let mut i = start;
        while i < len {
            if bytes[i] == b'"' {
                if i + 1 < len && bytes[i + 1] == b'"' {
                    i += 2;
                    continue;
                }
                let end = i;
                i += 1;
                while i < len && bytes[i] != b',' {
                    i += 1;
                }
                *pos = if i < len { i + 1 } else { len + 1 };
                return Some(&line[start..end]);
            }
            i += 1;
        }
        *pos = len + 1;
        return Some(&line[start..len]);
    }
    let start = *pos;
    let mut i = start;
    while i < len && bytes[i] != b',' {
        i += 1;
    }
    *pos = if i < len { i + 1 } else { len + 1 };
    Some(&line[start..i])
}

fn parse_mmss_seconds(text: &str) -> Option<f64> {
    let t = text.trim();
    if t.is_empty() {
        return None;
    }
    let mut parts = t.split(':');
    let p0: f64 = parts.next()?.trim().parse().ok()?;
    let val = match (parts.next(), parts.next(), parts.next()) {
        (None, _, _) => p0,
        (Some(s1), None, _) => p0 * 60.0 + s1.trim().parse::<f64>().ok()?,
        (Some(s1), Some(s2), None) => {
            p0 * 3600.0 + s1.trim().parse::<f64>().ok()? * 60.0 + s2.trim().parse::<f64>().ok()?
        }
        _ => return None,
    };
    if val.is_finite() { Some(val) } else { None }
}

/// Returns double[5]: [rowCount, lastTimeSec, avgFpsOrNeg1, firstBatteryOrNeg1, lastBatteryOrNeg1]
#[no_mangle]
pub extern "system" fn Java_com_onyx_perfmonitor_OnyxNative_readSessionQuickSummary(
    mut env: JNIEnv,
    _class: JClass,
    path: JString,
) -> jdoubleArray {
    if path.is_null() {
        return ptr::null_mut();
    }
    let path_str: String = match env.get_string(&path) {
        Ok(s) => s.into(),
        Err(_) => return ptr::null_mut(),
    };
    let Ok(file) = File::open(&path_str) else {
        return ptr::null_mut();
    };
    let mut reader = BufReader::with_capacity(64 * 1024, file);
    let mut line = String::with_capacity(512);

    let mut found_marker = false;
    loop {
        line.clear();
        match reader.read_line(&mut line) {
            Ok(0) => break,
            Ok(_) => {
                if line.trim_end_matches(&['\r', '\n'][..]) == "PERFORMANCE READINGS" {
                    found_marker = true;
                    break;
                }
            }
            Err(_) => return ptr::null_mut(),
        }
    }
    if !found_marker {
        return ptr::null_mut();
    }

    // Header row
    line.clear();
    if reader.read_line(&mut line).unwrap_or(0) == 0 {
        return ptr::null_mut();
    }
    let header = line.trim_end_matches(&['\r', '\n'][..]);
    let mut time_ms_col: isize = -1;
    let mut pos = 0usize;
    let mut idx = 0isize;
    while let Some(col) = next_csv_field(header, &mut pos) {
        if col.trim().eq_ignore_ascii_case("Time (ms)") {
            time_ms_col = idx;
        }
        idx += 1;
    }

    let time_offset: usize = if time_ms_col >= 0 { 1 } else { 0 };
    let fps_col: usize = 2 + time_offset;
    let bat_col: usize = 6 + time_offset;
    let max_needed_col: usize = bat_col.max(if time_ms_col >= 0 {
        time_ms_col as usize
    } else {
        0
    });

    let mut row_count: u64 = 0;
    let mut last_time: f64 = 0.0;
    let mut fps_sum: f64 = 0.0;
    let mut fps_count: u64 = 0;
    let mut first_bat: f64 = -1.0;
    let mut last_bat: f64 = -1.0;

    loop {
        line.clear();
        match reader.read_line(&mut line) {
            Ok(0) => break,
            Ok(_) => {}
            Err(_) => return ptr::null_mut(),
        }
        let row = line.trim_end_matches(&['\r', '\n'][..]);
        if row.is_empty() {
            continue;
        }

        let mut p = 0usize;
        let mut c0 = "";
        let mut time_ms_str = "";
        let mut fps_str = "";
        let mut bat_str = "";
        let mut col_idx = 0usize;

        while let Some(field) = next_csv_field(row, &mut p) {
            if col_idx == 0 {
                c0 = field;
            }
            if time_ms_col >= 0 && col_idx == time_ms_col as usize {
                time_ms_str = field;
            }
            if col_idx == fps_col {
                fps_str = field;
            }
            if col_idx == bat_col {
                bat_str = field;
            }
            col_idx += 1;
            if col_idx > max_needed_col && col_idx >= 8 {
                break;
            }
        }
        if col_idx < 8 {
            continue;
        }

        let mut ts = -1.0f64;
        if time_ms_col >= 0 {
            if let Ok(ms) = time_ms_str.trim().parse::<f64>() {
                if ms.is_finite() {
                    ts = ms / 1000.0;
                }
            }
        }
        if ts < 0.0 {
            ts = parse_mmss_seconds(c0).unwrap_or_else(|| {
                if row_count == 0 { 0.0 } else { last_time + 1.0 }
            });
        }
        last_time = ts;
        row_count += 1;

        if let Ok(v) = fps_str.trim().parse::<f64>() {
            if v.is_finite() && v > 0.0 {
                fps_sum += v;
                fps_count += 1;
            }
        }
        if let Ok(v) = bat_str.trim().parse::<f64>() {
            if v.is_finite() && v >= 0.0 {
                if first_bat < 0.0 {
                    first_bat = v;
                }
                last_bat = v;
            }
        }
    }

    if row_count == 0 {
        return ptr::null_mut();
    }

    let out: [jdouble; 5] = [
        row_count as f64,
        last_time,
        if fps_count > 0 {
            fps_sum / fps_count as f64
        } else {
            -1.0
        },
        first_bat,
        last_bat,
    ];

    match env.new_double_array(5) {
        Ok(arr) => {
            if env.set_double_array_region(&arr, 0, &out).is_ok() {
                arr.into_raw()
            } else {
                ptr::null_mut()
            }
        }
        Err(_) => ptr::null_mut(),
    }
}

// ============================================================================
// Single-pass native frame-pacing + 1% low + worst 1% / 1,000 frames engine
// ============================================================================

#[inline]
fn build_min_heap(heap: &mut [f64]) {
    let len = heap.len();
    for i in (0..(len / 2)).rev() {
        sift_down(heap, i);
    }
}

#[inline]
fn sift_down(heap: &mut [f64], mut idx: usize) {
    let len = heap.len();
    let half = len / 2;
    let val = heap[idx];
    while idx < half {
        let mut child = (idx << 1) + 1;
        let mut min_val = heap[child];
        let right = child + 1;
        if right < len && heap[right] < min_val {
            child = right;
            min_val = heap[right];
        }
        if val <= min_val {
            break;
        }
        heap[idx] = min_val;
        idx = child;
    }
    heap[idx] = val;
}

#[inline]
fn top_k_low_fps(window: &[f64], heap: &mut [f64]) -> f64 {
    let k = heap.len();
    heap.copy_from_slice(&window[..k]);
    if k < window.len() {
        build_min_heap(heap);
        for &iv in &window[k..] {
            if iv > heap[0] {
                heap[0] = iv;
                sift_down(heap, 0);
            }
        }
    }
    heap.sort_unstable_by(|a, b| a.total_cmp(b));
    let mut total = 0.0f64;
    for &iv in heap.iter().rev() {
        total += 1000.0 / iv;
    }
    total / k as f64
}

/// Returns double[11]:
/// [0] averageFrameTimeMs, [1] stdDevMs, [2] hitchCount, [3] jankCount, [4] bigJankCount,
/// [5] recordingGapCount, [6] recordingGapDurationMs, [7] validIntervalCount,
/// [8] refreshRateIntervalCount, [9] onePercentLow, [10] worstWindowedOnePercentLow
fn try_filled_vec<T: Clone>(len: usize, value: T) -> Option<Vec<T>> {
    let mut out = Vec::new();
    out.try_reserve_exact(len).ok()?;
    out.resize(len, value);
    Some(out)
}

#[no_mangle]
pub extern "system" fn Java_com_onyx_perfmonitor_OnyxNative_computeFrameStats(
    mut env: JNIEnv,
    _class: JClass,
    intervals_arr: JDoubleArray,
    count: jint,
    refresh_arr: JDoubleArray,
    refresh_count: jint,
    gaps_arr: JIntArray,
    gap_count: jint,
    percentile: jdouble,
    window_size: jint,
) -> jdoubleArray {
    // Validate JNI lengths before allocation or copying; invalid input must use
    // the Java fallback rather than leave an ArrayIndexOutOfBoundsException pending.
    if intervals_arr.is_null() || count <= 0 || refresh_count < 0 || gap_count < 0 {
        return ptr::null_mut();
    }
    if !matches!(env.get_array_length(&intervals_arr), Ok(len) if count <= len)
        || (refresh_count > 0 && (refresh_arr.is_null()
            || !matches!(env.get_array_length(&refresh_arr), Ok(len) if refresh_count <= len)))
        || (gap_count > 0 && (gaps_arr.is_null()
            || !matches!(env.get_array_length(&gaps_arr), Ok(len) if gap_count <= len))) {
        return ptr::null_mut();
    }
    let n = count as usize;
    let Some(mut intervals) = try_filled_vec(n, 0.0f64) else {
        return ptr::null_mut();
    };
    if env.get_double_array_region(&intervals_arr, 0, &mut intervals).is_err() {
        return ptr::null_mut();
    }

    let rf_n = (refresh_count as usize).min(n);
    let Some(mut refresh) = try_filled_vec(rf_n, 0.0f64) else {
        return ptr::null_mut();
    };
    if rf_n > 0 && env.get_double_array_region(&refresh_arr, 0, &mut refresh).is_err() {
        return ptr::null_mut();
    }

    let Some(mut gaps) = try_filled_vec(gap_count as usize, 0i32) else {
        return ptr::null_mut();
    };
    if gap_count > 0 && env.get_int_array_region(&gaps_arr, 0, &mut gaps).is_err() {
        return ptr::null_mut();
    }
    gaps.retain(|&x| x >= 0 && (x as usize) < n);
    gaps.sort_unstable();

    let win = window_size.max(0) as usize;
    let min_frames = if percentile.is_finite() && percentile > 0.0 && percentile <= 1.0 {
        (MIN_PERCENTILE_FRAME_COUNT / percentile).ceil() as usize
    } else {
        usize::MAX
    };
    let do_windowed = win <= n && win >= min_frames && win >= MIN_PERCENTILE_FRAME_COUNT as usize;
    let win_k = if do_windowed {
        ((win as f64) * percentile).ceil() as usize
    } else {
        0
    };
    let win_step = (win / 2).max(1);

    // Compact the JNI copy in place: write index never exceeds read index.
    // This removes a second allocation proportional to the session length.
    let mut valid_count = 0usize;
    let Some(mut ring) = try_filled_vec(if do_windowed { win } else { 0 }, 0.0f64) else {
        return ptr::null_mut();
    };
    let Some(mut heap) = try_filled_vec(win_k, 0.0f64) else {
        return ptr::null_mut();
    };

    let mut rec_gaps = 0i64;
    let mut rec_gap_dur = 0.0f64;
    let mut total = 0.0f64;
    let mut janks = 0i64;
    let mut big_janks = 0i64;
    let mut rf_valid = 0i64;

    let mut worst_low = -1.0f64;
    let mut seg_len = 0usize;
    let mut last_eval_end: isize = -1;
    let mut gap_cursor = 0usize;

    for i in 0..n {
        if do_windowed && !gaps.is_empty() {
            while gap_cursor < gaps.len() && (gaps[gap_cursor] as usize) < i {
                gap_cursor += 1;
            }
            if gap_cursor < gaps.len() && (gaps[gap_cursor] as usize) == i && seg_len > 0 {
                if seg_len >= win && last_eval_end != seg_len as isize {
                    let low = top_k_low_fps(&ring, &mut heap);
                    if low >= 0.0 && (worst_low < 0.0 || low < worst_low) {
                        worst_low = low;
                    }
                }
                seg_len = 0;
                last_eval_end = -1;
            }
        }

        let v = intervals[i];
        if !v.is_finite() || v < MIN_VALID_INTERVAL_MS {
            continue;
        }
        if v > RECORDING_GAP_THRESHOLD_MS {
            rec_gaps += 1;
            rec_gap_dur += v;
            if do_windowed && seg_len > 0 {
                if seg_len >= win && last_eval_end != seg_len as isize {
                    let low = top_k_low_fps(&ring, &mut heap);
                    if low >= 0.0 && (worst_low < 0.0 || low < worst_low) {
                        worst_low = low;
                    }
                }
                seg_len = 0;
                last_eval_end = -1;
            }
            continue;
        }

        intervals[valid_count] = v;
        valid_count += 1;
        total += v;

        if i < refresh.len() {
            let rf = refresh[i];
            if rf.is_finite() && rf > 0.0 {
                rf_valid += 1;
                if v > rf * JANK_MULTIPLIER {
                    janks += 1;
                }
                if v > rf * BIG_JANK_MULTIPLIER {
                    big_janks += 1;
                }
            }
        }

        if do_windowed {
            ring[seg_len % win] = v;
            seg_len += 1;
            if seg_len >= win && (seg_len - win) % win_step == 0 {
                let low = top_k_low_fps(&ring, &mut heap);
                if low >= 0.0 && (worst_low < 0.0 || low < worst_low) {
                    worst_low = low;
                }
                last_eval_end = seg_len as isize;
            }
        }
    }

    if do_windowed && seg_len >= win && last_eval_end != seg_len as isize {
        let low = top_k_low_fps(&ring, &mut heap);
        if low >= 0.0 && (worst_low < 0.0 || low < worst_low) {
            worst_low = low;
        }
    }

    let usable = &mut intervals[..valid_count];
    let out: [jdouble; 11] = if valid_count == 0 {
        [
            -1.0,
            -1.0,
            -1.0,
            -1.0,
            -1.0,
            rec_gaps as f64,
            rec_gap_dur,
            0.0,
            0.0,
            -1.0,
            -1.0,
        ]
    } else {
        let avg = total / valid_count as f64;
        let mut sq_sum = 0.0f64;
        for &v in usable.iter() {
            let d = v - avg;
            sq_sum += d * d;
        }
        let std_dev = (sq_sum / valid_count as f64).sqrt();

        let mid = valid_count / 2;
        let median = {
            let (lower, middle, _) = usable.select_nth_unstable_by(mid, |a, b| a.total_cmp(b));
            if valid_count % 2 == 0 {
                // In the partition, the largest lower element is the other median.
                let lower_median = lower.iter().copied().fold(0.0f64, f64::max);
                (lower_median + *middle) / 2.0
            } else {
                *middle
            }
        };
        let hitch_threshold = median * HITCH_MULTIPLIER;
        let hitches = usable.iter().filter(|&&v| v > hitch_threshold).count() as f64;

        let one_pct_low = if valid_count >= min_frames {
            let k = ((valid_count as f64) * percentile).ceil() as usize;
            let start = valid_count - k;
            if start > 0 {
                usable.select_nth_unstable_by(start, |a, b| a.total_cmp(b));
            }
            let slowest = &mut usable[start..];
            // Only sort the selected tail; preserve Java's ascending-FPS sum order.
            slowest.sort_unstable_by(|a, b| a.total_cmp(b));
            let mut sum_fps = 0.0f64;
            for &v in slowest.iter().rev() {
                sum_fps += 1000.0 / v;
            }
            sum_fps / k as f64
        } else {
            -1.0
        };

        [
            avg,
            std_dev,
            hitches,
            if rf_valid > 0 { janks as f64 } else { -1.0 },
            if rf_valid > 0 { big_janks as f64 } else { -1.0 },
            rec_gaps as f64,
            rec_gap_dur,
            valid_count as f64,
            rf_valid as f64,
            one_pct_low,
            worst_low,
        ]
    };

    match env.new_double_array(11) {
        Ok(arr) => {
            if env.set_double_array_region(&arr, 0, &out).is_ok() {
                arr.into_raw()
            } else {
                ptr::null_mut()
            }
        }
        Err(_) => ptr::null_mut(),
    }
}

#[cfg(test)]
mod fd_cache_tests {
    use super::*;
    use std::sync::atomic::{AtomicU64, Ordering as AtomicOrdering};

    struct TempFile(std::path::PathBuf);
    impl TempFile {
        fn new(contents: &[u8]) -> Self {
            static NEXT: AtomicU64 = AtomicU64::new(0);
            let p = std::env::temp_dir().join(format!("onyx-fd-{}-{}", std::process::id(),
                NEXT.fetch_add(1, AtomicOrdering::Relaxed)));
            std::fs::write(&p, contents).unwrap();
            Self(p)
        }
        fn path(&self) -> &str { self.0.to_str().unwrap() }
    }
    impl Drop for TempFile {
        fn drop(&mut self) { let _ = std::fs::remove_file(&self.0); }
    }

    #[test]
    fn reads_first_line_whole_and_limit() {
        let f = TempFile::new(b"123\n456\n");
        assert_eq!(pread_all_cached(f.path(), true, 64).as_slice(), b"123");
        assert_eq!(pread_all_cached(f.path(), false, 64).as_slice(), b"123\n456\n");
        assert_eq!(pread_all_cached(f.path(), false, 2).as_slice(), b"12");
        assert_eq!(read_fresh_unseekable(f.path(), true, 64).as_slice(), b"123");
    }

    #[test]
    fn expired_entry_is_removed() {
        let f = TempFile::new(b"old");
        let mut cache = FdCache::new();
        let now = Instant::now();
        let entry = Arc::new(CachedFd { file: File::open(f.path()).unwrap(), opened_at: now,
            read_lock: Mutex::new(()), unseekable: AtomicBool::new(false) });
        cache.insert(f.path(), Arc::clone(&entry), now);
        assert!(cache.lookup(f.path(), now).is_some());
        assert!(cache.lookup(f.path(), now + FD_MAX_AGE).is_none());
        // In-flight reference remains usable after eviction.
        assert_eq!(pread_entry(&entry, false, 64).unwrap().as_slice(), b"old");
    }

    #[test]
    fn replacement_does_not_get_evicted_by_old_reader() {
        let f = TempFile::new(b"old");
        let mut cache = FdCache::new();
        let now = Instant::now();
        let entry = |file: File| Arc::new(CachedFd { file, opened_at: now,
            read_lock: Mutex::new(()), unseekable: AtomicBool::new(false) });
        let old = entry(File::open(f.path()).unwrap());
        let new = entry(File::open(f.path()).unwrap());
        cache.insert(f.path(), Arc::clone(&old), now);
        cache.evict_if_same(f.path(), &old);
        cache.insert(f.path(), Arc::clone(&new), now);
        cache.evict_if_same(f.path(), &old);
        assert!(Arc::ptr_eq(&cache.lookup(f.path(), now).unwrap(), &new));
        cache.clear();
        assert!(cache.lookup(f.path(), now).is_none());
        assert_eq!(pread_entry(&old, false, 64).unwrap().as_slice(), b"old");
    }

    #[test]
    fn empty_old_descriptor_reopens_replaced_path() {
        let f = TempFile::new(b"");
        let old = get_cached_fd(f.path()).unwrap();
        let replacement = TempFile::new(b"new\n");
        std::fs::rename(&replacement.0, &f.0).unwrap();
        assert_eq!(pread_all_cached(f.path(), true, 64).as_slice(), b"new");
        assert_eq!(pread_entry(&old, false, 64).unwrap().as_slice(), b"");
    }

    #[test]
    fn lru_is_bounded_and_keeps_recent_entry() {
        let f = TempFile::new(b"1");
        let now = Instant::now();
        let mut cache = FdCache::new();
        for i in 0..MAX_CACHED_FDS {
            let entry = Arc::new(CachedFd { file: File::open(f.path()).unwrap(), opened_at: now,
                read_lock: Mutex::new(()), unseekable: AtomicBool::new(false) });
            cache.insert(&i.to_string(), entry, now + Duration::from_millis(i as u64));
        }
        cache.lookup("0", now + Duration::from_secs(1)).unwrap();
        let new = Arc::new(CachedFd { file: File::open(f.path()).unwrap(), opened_at: now,
            read_lock: Mutex::new(()), unseekable: AtomicBool::new(false) });
        cache.insert("new", new, now + Duration::from_secs(2));
        assert_eq!(cache.fds.len(), MAX_CACHED_FDS);
        assert!(cache.fds.contains_key("0"));
        assert!(!cache.fds.contains_key("1"));
    }
}

#[cfg(test)]
mod native_reliability_tests {
    use super::*;
    use std::io::Write;
    use std::net::Shutdown;
    use std::os::unix::net::UnixStream;

    #[test]
    fn stops_parsing_but_drains_to_eof() {
        let (reader, mut writer) = UnixStream::pair().unwrap();
        let data = b"first\nsecond\nthird\n";
        writer.write_all(data).unwrap();
        writer.shutdown(Shutdown::Write).unwrap();
        let mut seen = Vec::new();
        let bytes = stream_pipe_lines(reader.as_raw_fd(), 1000, 1024, |line| {
            seen.push(line.to_owned());
            PipeLineControl::Stop
        }).unwrap();
        assert_eq!(seen, vec!["first".to_owned()]);
        assert_eq!(bytes, data.len());
        let mut byte = [0u8; 1];
        assert_eq!(unsafe { libc::read(reader.as_raw_fd(), byte.as_mut_ptr().cast(), 1) }, 0);
    }

    #[test]
    fn drain_remains_bounded_by_deadline() {
        let (reader, mut writer) = UnixStream::pair().unwrap();
        writer.write_all(b"first\n").unwrap();
        let result = stream_pipe_lines(reader.as_raw_fd(), 30, 1024, |_| PipeLineControl::Stop);
        assert_eq!(result.unwrap_err(), "direct dump pipe timeout");
    }

    #[test]
    fn allocation_capacity_overflow_returns_none() {
        assert!(try_filled_vec(usize::MAX, 0.0f64).is_none());
        assert_eq!(try_filled_vec(3, 0.0f64).unwrap(), vec![0.0; 3]);
    }
}
