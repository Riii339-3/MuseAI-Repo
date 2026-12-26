//! URL の紅葉（redaction）。
//!
//! 要件: URL をログに出さない（`docs/phase0/03-security-licensing.md` §5.3）。
//! 同一 URL かどうかを追跡できる必要はあるので、ハッシュを 8 桁だけ残す。

use sha2::{Digest, Sha256};

/// `scheme://host/<hash8>` の形に丸める。パスとクエリは捨てる。
pub fn redact_url(url: &str) -> String {
    let (scheme, rest) = match url.split_once("://") {
        Some((s, r)) => (s, r),
        None => ("", url),
    };
    // authority の終わりは最初の '/', '?' または '#'
    let host_end = rest
        .find(|c| c == '/' || c == '?' || c == '#')
        .unwrap_or(rest.len());
    let host = &rest[..host_end];

    let mut hasher = Sha256::new();
    hasher.update(url.as_bytes());
    let digest = hasher.finalize();
    let short = digest[..4]
        .iter()
        .map(|b| format!("{b:02x}"))
        .collect::<String>();

    if scheme.is_empty() {
        format!("<{short}>")
    } else {
        format!("{scheme}://{host}/<{short}>")
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hides_path_and_query() {
        let shown = redact_url("https://example.test/path/to/file.BEE?token=abcdef123456&x=1");
        assert!(shown.starts_with("https://example.test/"));
        assert!(!shown.contains("token"));
        assert!(!shown.contains("abcdef"));
        assert!(!shown.contains("path"));
        assert!(shown.contains("<"));
    }

    #[test]
    fn stable_for_same_url() {
        let a = redact_url("https://example.test/a.BEE?x=1");
        let b = redact_url("https://example.test/a.BEE?x=1");
        assert_eq!(a, b);
    }

    #[test]
    fn differs_for_different_url() {
        let a = redact_url("https://example.test/a.BEE");
        let b = redact_url("https://example.test/b.BEE");
        assert_ne!(a, b);
    }
}
