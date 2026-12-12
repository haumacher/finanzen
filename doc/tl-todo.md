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
