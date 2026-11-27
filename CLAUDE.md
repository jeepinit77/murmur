# Murmur

## When a reading format or a way to add something changes

Whenever Murmur gains (or loses) a format it can read, such as a new file type, or a way to add
something, such as a new share target or intent filter, review these in the same change:

- The welcome tour's "Add something to read" page (`AddPage` in `ui/screens/WelcomeScreen.kt`).
  It must stay concise and still name every format and every way in. Formats that only the play
  build supports are shown only when that build can read them.
- The Add menu in the library (`ui/screens/LibraryScreen.kt`) and its file picker types.
- The manifest intent filters (`app/src/main/AndroidManifest.xml` and the play build's own).
- README.md, where it lists what Murmur reads.
