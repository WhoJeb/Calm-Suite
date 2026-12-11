//! iCalendar (.ics) files: `parse` reads the format, `import` brings events
//! into a calendar (through the mutation module, so they sync), `export`
//! writes calendars out.

pub mod export;
pub mod import;
pub mod parse;
