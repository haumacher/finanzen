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
- **When fixed:** remove that paragraph from `doc/debian.md` and this entry.

## TL #30744: the generated initial password of root is not logged prominently

- **Found:** 2026-12-07, TopLogic 8.0.0-rc1 (since TL #30407 the console box is gone; the password
  is one `INFO` line of `PersonManager` in the middle of the start log).
- **Effect:** on a new database without `tl_initial_password`, the password of `root` has to be
  searched in the log (`grep "Initial password"`).
- **Workaround:** none needed in the app. The Debian package sets `tl_initial_password` itself
  (`/etc/finanzen/secrets.env`), and the `tl-app` start of the development setup sets it too
  (`root` / `root1234`).
- **When fixed:** remove this entry.
