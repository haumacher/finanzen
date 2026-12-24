# TopLogic engine gaps

Engine limitations and defects this app has run into: the TL ticket, what the app does about it
(a workaround only where it is minimal and was asked for), and what to remove once the fix has
shipped. After an engine upgrade, go through the entries and drop the ones that are fixed.

## TL #30989: error in the log at the start: undefined theme setting `ICON_COPY`

- **Found:** 2026-12-24, TopLogic 8.1.0-alpha5, in every application without the classic UI.
- **Effect:** each start logs `Theme 'core': Reference to undefined setting 'ICON_COPY' in
  '...Icons.ATTRIBUTE_TABLE_COPY'`. Nothing visible: the command shows its default icon.
- **Workaround:** none. In a check of the start log this one `ERROR` is expected.
- **When fixed:** remove this entry.
