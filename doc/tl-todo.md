# TopLogic engine gaps

Engine limitations and defects this app has run into: the TL ticket, what the app does about it
(a workaround only where it is minimal and was asked for), and what to remove once the fix has
shipped. After an engine upgrade, go through the entries and drop the ones that are fixed.

## TL #30743: undeploying the app leaks its class loader

- **Found:** 2026-12-07, TopLogic 8.0.0-rc1, Tomcat 10.1.55, when the Debian package was tested
  (deploy and undeploy without restarting Tomcat).
- **Effect:** each undeployment in the same Tomcat process leaves the app's class loader behind
  (about 17,500 classes, about 106 MB of metaspace). Tomcat reports the thread-local
  `ThreadContext.SecurityState` on its deployer thread and, with the AI modules, the threads
  `browser-filter-proxy-accept` (`FilteringProxy`), `boundedElastic-*` (Reactor) and an
  `HttpClient-*-SelectorManager`.
- **Workaround:** none in the app. `doc/debian.md` ("Upgrading") tells the operator to restart
  Tomcat after many upgrades or reconfigurations.
- **Status:** fixed in the engine on 2026-12-09 (ticket closed), but after 8.1.0-alpha2 was built: still
  open with the version this app uses.
- **When fixed** (first release that contains the ticket): remove that paragraph from `doc/debian.md` and this entry.

## TL #30842: a PDF attachment is sent as it is, also to a model server that takes only text and images

- **Found:** 2026-12-12, TopLogic 8.1.0-alpha2, with a self-hosted model.
- **Effect:** the request is refused (`INVALID_REQUEST`), although the model reads images. In this app a
  receipt could not be read; a PDF in the chat of the assistant probably fails, too (not tried).
- **Workaround** (asked for by the user): `ReceiptContent` converts a receipt page by page to text and
  image before the call. The chat has none.
- **When fixed:** let the engine convert, remove `ReceiptContent` with its setting `pdf-input`, its
  messages (`finanzen.receipt.tooLong`, `.unreadable`) and `TestReceiptContent`, and adapt the README
  section "Belege über den Assistenten" and `CLAUDE.md`. Compare the results on scans first.

## TL #30843: a client of the MCP endpoint cannot hand a file to a tool

- **Found:** 2026-12-13, TopLogic 8.1.0-alpha2, with the app's own MCP tools.
- **Effect:** no tool parameter can be a file, and the object tools refuse binary attributes; a tool does
  not know the host of the request either.
- **Workaround:** the app has its own upload: the tool `prepare_upload` issues a one-time address
  (`UploadTickets`, in memory, 15 minutes, 25 MB), `UploadServlet` imports what is sent there,
  `AgentAddressFilter` supplies the host.
- **When fixed:** replace `FinanceTools.prepareUpload` by an import tool with a `BinaryData` parameter,
  remove those three classes, their entries in `web.xml` and `TestUploadTickets`, and adapt the
  `<instructions>` in the `MCPServerService` configuration, the README section on the MCP endpoint and
  `CLAUDE.md`.
