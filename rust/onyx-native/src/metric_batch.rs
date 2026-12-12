//! Read-only profiled metrics blocks. All paths and the complete plan are
//! validated before the first read; unsupported plans fall back to Java.
use std::cell::RefCell;
use std::collections::HashMap;
use std::fmt::Write;

const MAX_PLAN: usize = 64 * 1024;
const MAX_ROWS: usize = 512;
const MAX_FIELDS: usize = 2048;
const MAX_OUTPUT: usize = 100 * 1024;

fn safe_path(path: &str) -> bool {
    // Restrict to sysfs here. Other valid Java paths (including GPU proc nodes)
    // use the existing Java route. No widening of the privileged path policy.
    path.starts_with("/sys/") && path.len() <= 300 && !path.contains("..")
        && path.bytes().all(|b| b.is_ascii_alphanumeric() || b"_./,@+:-".contains(&b))
}

fn safe_type(value: &str) -> bool {
    !value.is_empty() && value.len() <= 256
        && value.bytes().all(|b| b.is_ascii_alphanumeric() || b"_.-".contains(&b))
}

fn valid_plan(plan: &str, cpu: bool) -> bool {
    if plan.is_empty() || plan.len() > MAX_PLAN || !plan.ends_with('\n') { return false; }
    let mut stage = 0;
    let mut fields = 0;
    for (row, line) in plan.lines().enumerate() {
        if row >= MAX_ROWS { return false; }
        let mut parts = line.split('\t');
        let tag = parts.next().unwrap_or("");
        if cpu {
            match tag {
                "S" if row == 0 && parts.next().is_none() => {},
                "F" => {
                    for path in parts {
                        fields += 1;
                        if fields > MAX_FIELDS || !safe_path(path.strip_prefix('*').unwrap_or(path)) {
                            return false;
                        }
                    }
                }
                _ => return false,
            }
        } else {
            match tag {
                "G" if stage == 0 => {
                    if !parts.next().map_or(false, safe_path) || parts.next().is_some() { return false; }
                }
                "T" if stage <= 1 => {
                    stage = 1;
                    if !matches!(parts.next(), Some("CPU" | "GPU" | "SOC")) { return false; }
                    if !parts.next().map_or(false, |p| safe_path(p.strip_prefix('*').unwrap_or(p)))
                        || parts.next().is_some() { return false; }
                }
                "D" => {
                    stage = 2;
                    if !parts.next().map_or(false, safe_type) || !parts.next().map_or(false, safe_path)
                        || parts.next().is_some() { return false; }
                }
                _ => return false,
            }
        }
    }
    true
}

// Each helper thread retains at most one validated CPU plan and one tail plan.
// Exact content equality is required; an invalid plan never enters the cache.
// This stores only immutable read instructions, never readings or descriptors.
thread_local! {
    static VALIDATED_PLANS: RefCell<[Option<String>; 2]> = RefCell::new([None, None]);
}

fn validated(plan: &str, cpu: bool) -> bool {
    VALIDATED_PLANS.with(|cache| {
        let mut plans = cache.borrow_mut();
        let slot = &mut plans[if cpu { 0 } else { 1 }];
        if slot.as_deref() == Some(plan) { return true; }
        if !valid_plan(plan, cpu) { return false; }
        *slot = Some(plan.to_owned());
        true
    })
}

// Reuse the read buffer as the String for the common valid-UTF8 case.
// Match the previous lossy decode and Rust trim behavior on unusual sensors.
pub(super) fn owned_sensor_text(bytes: Vec<u8>, trim: bool) -> String {
    let mut value = String::from_utf8(bytes)
        .unwrap_or_else(|error| String::from_utf8_lossy(error.as_bytes()).into_owned());
    if trim {
        let start = value.len() - value.trim_start().len();
        let end = value.trim_end().len();
        if start >= end { value.clear(); }
        else {
            value.truncate(end);
            if start > 0 { value.drain(..start); }
        }
    }
    value
}

fn integer(value: &str, signed: bool) -> bool {
    let digits = if signed { value.strip_prefix('-').unwrap_or(value) } else { value };
    !digits.is_empty() && digits.bytes().all(|b| b.is_ascii_digit())
}

fn positive(value: &str) -> bool {
    integer(value, false) && value.bytes().any(|b| b != b'0')
}

// Only paths marked as repeated by the existing Java spec share a snapshot.
// The map lives for one block invocation, never across samples or owners.
fn sample<'a>(token: &'a str, shared: &mut HashMap<&'a str, String>,
    read: &mut impl FnMut(&str, bool) -> String, use_value: impl FnOnce(&str, &str)) {
    if let Some(path) = token.strip_prefix('*') {
        let value = shared.entry(path).or_insert_with(|| read(path, false));
        use_value(path, value);
    } else {
        let value = read(token, false);
        use_value(token, &value);
    }
}

pub(super) fn read_block(plan: &str, cpu: bool,
    mut read: impl FnMut(&str, bool) -> String) -> Option<String> {
    if !validated(plan, cpu) { return None; }
    let mut out = String::with_capacity(2048);
    let mut shared = HashMap::new();
    if cpu {
        out.push_str("__PROC_STAT__\n");
        let mut lines = plan.lines().peekable();
        if lines.peek() == Some(&"S") {
            lines.next();
            let stat = read("/proc/stat", true);
            out.push_str(&stat);
            if !stat.ends_with('\n') { out.push('\n'); }
        }
        out.push_str("__CPU_FREQ__\n");
        for line in lines {
            let mut found = false;
            for path in line.split('\t').skip(1) {
                sample(path, &mut shared, &mut read, |_, value| {
                    if positive(value) {
                        out.push_str(value);
                        out.push('\n');
                        found = true;
                    }
                });
                if found { break; }
            }
            if !found { out.push_str("-1\n"); }
            if out.len() > MAX_OUTPUT { return None; }
        }
    } else {
        out.push_str("__GPU_LOAD_BLOCK__\n");
        let mut stage = 0;
        for line in plan.lines() {
            let mut parts = line.split('\t');
            match parts.next()? {
                "G" => {
                    let path = parts.next()?;
                    let value = read(path, false);
                    if !value.is_empty() { writeln!(&mut out, "{value} {path}").ok()?; }
                }
                "T" => {
                    if stage == 0 { out.push_str("__THERMAL_BLOCK__\n"); stage = 1; }
                    let kind = parts.next()?;
                    sample(parts.next()?, &mut shared, &mut read, |path, value| {
                        if integer(value, true) {
                            out.push_str(kind); out.push(' '); out.push_str(value);
                            out.push(' '); out.push_str(path); out.push('\n');
                        }
                    });
                }
                "D" => {
                    if stage == 0 { out.push_str("__THERMAL_BLOCK__\n"); }
                    if stage < 2 { out.push_str("__COOLING_BLOCK__\n"); stage = 2; }
                    let kind = parts.next()?;
                    let dir = parts.next()?;
                    let cur = read(&format!("{dir}/cur_state"), false);
                    let max = read(&format!("{dir}/max_state"), false);
                    if !cur.is_empty() && !max.is_empty() {
                        writeln!(&mut out, "{kind} {cur} {max}").ok()?;
                    }
                }
                _ => return None,
            }
            if out.len() > MAX_OUTPUT { return None; }
        }
        if stage == 0 { out.push_str("__THERMAL_BLOCK__\n"); }
        if stage < 2 { out.push_str("__COOLING_BLOCK__\n"); }
    }
    if out.len() > MAX_OUTPUT { None } else { Some(out) }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn cpu_lazy_candidates_and_shared_policy() {
        let plan = "S\nF\t/sys/zero\t*/sys/policy\t/sys/unused\nF\t*/sys/policy\nF\n";
        let mut reads = Vec::new();
        let result = read_block(plan, true, |p, stat| {
            reads.push(p.to_owned());
            match p {
                "/proc/stat" if stat => "cpu 1 2 3\n",
                "/sys/zero" => "0",
                "/sys/policy" => "000123",
                _ => panic!("unexpected read"),
            }.into()
        }).unwrap();
        assert_eq!(result, "__PROC_STAT__\ncpu 1 2 3\n__CPU_FREQ__\n000123\n000123\n-1\n");
        assert_eq!(reads, ["/proc/stat", "/sys/zero", "/sys/policy"]);
    }

    #[test]
    fn missing_cpu_and_signed_temperature() {
        assert_eq!(read_block("F\t/sys/no\n", true, |_, _| String::new()).unwrap(),
            "__PROC_STAT__\n__CPU_FREQ__\n-1\n");
        let mut reads = 0;
        let result = read_block("T\tCPU\t*/sys/temp\nT\tSOC\t*/sys/temp\n", false, |_, _| {
            reads += 1; "-10".into()
        }).unwrap();
        assert_eq!(reads, 1);
        assert_eq!(result, "__GPU_LOAD_BLOCK__\n__THERMAL_BLOCK__\nCPU -10 /sys/temp\nSOC -10 /sys/temp\n__COOLING_BLOCK__\n");
    }

    #[test]
    fn gpu_and_cooling_marker_order() {
        let result = read_block("G\t/sys/gpu\nD\tcpu-0\t/sys/cool\n", false, |p, _| {
            match p {
                "/sys/gpu" => "45 100", "/sys/cool/cur_state" => "1",
                "/sys/cool/max_state" => "5", _ => "",
            }.into()
        }).unwrap();
        assert_eq!(result, "__GPU_LOAD_BLOCK__\n45 100 /sys/gpu\n__THERMAL_BLOCK__\n__COOLING_BLOCK__\ncpu-0 1 5\n");
    }

    #[test]
    fn invalid_plan_rejected_before_any_io() {
        for plan in ["F\t/sys/ok\nF\t/etc/passwd\n", "F\t/sys/../proc\n", "F\t/sys/path with space\n", "F\t/sys/a\nS\n"] {
            assert!(read_block(plan, true, |_, _| panic!("unexpected read")).is_none());
        }
        assert!(read_block("G\t/proc/vendor\n", false, |_, _| panic!("unexpected read")).is_none());
    }

    #[test]
    fn validated_plans_are_exact_and_separated_by_group() {
        let cpu = "F\t/sys/freq\n";
        let tail = "G\t/sys/load\n";
        assert!(validated(cpu, true));
        assert!(validated(tail, false));
        assert!(!validated(cpu, false));
        assert!(!validated("F\t/sys/../proc\n", true));
        VALIDATED_PLANS.with(|cache| {
            let plans = cache.borrow();
            assert_eq!(plans[0].as_deref(), Some(cpu));
            assert_eq!(plans[1].as_deref(), Some(tail));
        });
        let changed = "F\t/sys/other\n";
        assert!(validated(changed, true));
        VALIDATED_PLANS.with(|cache| {
            assert_eq!(cache.borrow()[0].as_deref(), Some(changed));
        });
    }

    #[test]
    fn owned_text_preserves_lossy_and_trim_semantics() {
        for bytes in [b"  123 \r\n".as_slice(), b"\xff  ", b" \t\n", "\u{2003}abc\u{2003}".as_bytes(), b""] {
            let expected = String::from_utf8_lossy(bytes);
            assert_eq!(owned_sensor_text(bytes.to_vec(), true), expected.trim());
            assert_eq!(owned_sensor_text(bytes.to_vec(), false), &*expected);
        }
    }

    #[test]
    fn fresh_values_on_every_call() {
        let plan = "F\t*/sys/freq\nF\t*/sys/freq\n";
        let mut reads = 0;
        for expected in 1..=2 {
            let block = read_block(plan, true, |_, _| { reads += 1; reads.to_string() }).unwrap();
            assert!(block.ends_with(&format!("{expected}\n{expected}\n")));
        }
        assert_eq!(reads, 2);
    }
}
