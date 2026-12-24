//! Java's `char`.

use std::fmt;

/// A Java `char`: one UTF-16 unit.
///
/// Not a Rust `char`, which is a whole character. Characters outside the basic plane, such as most emoji, take
/// two of these, and half of one is a valid `JavaChar`.
#[derive(Clone, Copy, Default, PartialEq, Eq, PartialOrd, Ord, Hash)]
#[repr(transparent)]
pub struct JavaChar(pub u16);

impl JavaChar {
    /// The character, unless this is only half of one.
    pub fn to_char(self) -> Option<char> {
        char::from_u32(self.0.into())
    }
}

impl From<u16> for JavaChar {
    fn from(unit: u16) -> JavaChar {
        JavaChar(unit)
    }
}

impl From<JavaChar> for u16 {
    fn from(c: JavaChar) -> u16 {
        c.0
    }
}

/// Fails for characters that need two units.
impl TryFrom<char> for JavaChar {
    type Error = std::num::TryFromIntError;
    fn try_from(c: char) -> Result<JavaChar, Self::Error> {
        u16::try_from(u32::from(c)).map(JavaChar)
    }
}

impl PartialEq<char> for JavaChar {
    fn eq(&self, other: &char) -> bool {
        u32::from(self.0) == u32::from(*other)
    }
}

impl PartialEq<u16> for JavaChar {
    fn eq(&self, other: &u16) -> bool {
        self.0 == *other
    }
}

/// Half a character is shown as U+FFFD.
impl fmt::Display for JavaChar {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        self.to_char().unwrap_or(char::REPLACEMENT_CHARACTER).fmt(f)
    }
}

impl fmt::Debug for JavaChar {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self.to_char() {
            Some(c) => fmt::Debug::fmt(&c, f),
            None => write!(f, "'\\u{{{:x}}}'", self.0),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::JavaChar;

    #[test]
    fn conversions() {
        let c = JavaChar::try_from('\u{6771}').unwrap();
        assert!(c == '\u{6771}' && c == 0x6771u16 && c.to_char() == Some('\u{6771}') && u16::from(c) == 0x6771);
        assert!(JavaChar::try_from('\u{1F600}').is_err());
        assert_eq!(JavaChar(0xD83D).to_char(), None);
        assert_eq!(format!("{} {:?} {:?}", JavaChar(97), JavaChar(97), JavaChar(0xD83D)), "a 'a' '\\u{d83d}'");
    }
}
