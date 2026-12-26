# The Debian package

Finanzen installs on Debian 13 (trixie) or newer, and on Ubuntu 24.04, as the package `finanzen`. It
runs the war in the distribution's Tomcat 10 (`tomcat10`, Jakarta EE 10) on Java 21
(`java21-runtime-headless`, which TopLogic 8 requires; Debian 12 has no Java 21 of its own) and keeps
its data in an H2 database under `/var/lib/finanzen`. The packaging follows the one of E-Home
(`haumacher/ehome`, `doc/debian.md` there).

## Installing

GitHub Pages serves a signed apt repository at <https://haumacher.github.io/finanzen/> with one
suite, `stable`: the newest two releases.

```bash
sudo curl -fsSLo /usr/share/keyrings/finanzen-archive-keyring.gpg https://haumacher.github.io/finanzen/finanzen-archive-keyring.gpg
echo "deb [signed-by=/usr/share/keyrings/finanzen-archive-keyring.gpg] https://haumacher.github.io/finanzen stable main" \
  | sudo tee /etc/apt/sources.list.d/finanzen.list
sudo apt update && sudo apt install finanzen
sudo grep 'Initial password' /var/log/finanzen/finanzen.log   # after the first start, about a minute
```

A downloaded package (a release asset, or the artifact `finanzen-deb` of a workflow run) installs
with `sudo apt install ./finanzen_<version>_all.deb`.

The app is at `http://<host>:8080/finanzen/view/`. Log in as `root` with the password in the log: the
engine generates it when the first start creates the database (about a minute) and writes it to
`/var/log/finanzen/finanzen.log`, once. There is no default password. Change it in the application
afterwards.

**The package never restarts Tomcat**, neither at the installation nor at an upgrade, a change of the
settings or the removal: other applications of the same Tomcat keep running. The app is deployed by
putting its context descriptor, a link to `/etc/finanzen/context.xml`, into the directory Tomcat watches
(`autoDeploy`, Debian's default) and undeployed by taking the link away. And **nothing of Finanzen reaches the JVM**: its settings are JNDI
entries of its own context (`java:comp/env/tl/<name>`, which TopLogic reads before system properties
and environment variables), never environment variables of Tomcat, which every other TopLogic
application of the same JVM would read as well.

`tomcat10.service` runs with `ProtectSystem=strict`: the package's drop-in grants `/var/lib/finanzen`
and `/var/log/finanzen` from Tomcat's next start (the log directory optional, so that a missing one
never keeps Tomcat from starting), and a Tomcat that runs already gets each directory it cannot write
bound into its namespace with `systemctl bind tomcat10 <directory>` (systemd 248 or newer; Debian 13
has 257). Where that is not possible for one of the two, the package installs without deploying and
says what to do (restart Tomcat when it suits, then `dpkg-reconfigure finanzen`). Finanzen shares the
heap with the other applications of the Tomcat; sizing it is the administrator's choice (`JAVA_OPTS`
in `/etc/default/tomcat10`, effective at Tomcat's next start). Tomcat runs on the system's default
Java; where that is not Java 21, set `JAVA_HOME` there.

## Configuration, data and logs

| Path | What |
| --- | --- |
| `/usr/share/finanzen/finanzen.war` | The app. |
| `/etc/finanzen/context.xml` | The settings: Tomcat's context `/finanzen` with one `<Environment name="tl/...">` entry per setting and the valve of the reverse proxy. A conffile of the package (`root:root`, mode 0644), so it holds no secrets. |
| `/etc/tomcat10/Catalina/localhost/finanzen.xml` | A symbolic link to it, created by `postinst`. The link deploys the app. |
| `/usr/lib/systemd/system/tomcat10.service.d/finanzen.conf` | Write access to the data and the log from Tomcat's next start (`ReadWritePaths`); nothing else. |
| `/var/lib/finanzen` | The data (owner `tomcat`, mode 0750): the database `h2.mv.db`, the uploaded documents (`var/`), the backups of the upgrades (`backup/`). |
| `/var/lib/finanzen/secrets` | The secrets, one file per secret named as it (owner `tomcat`, mode 0600, the directory 0700; `tl_secrets_dir`): the generated password of the database `h2_passwd`, and those set on the page *Administration › System › Secrets*, used from the next request on. |
| `/var/lib/finanzen/autoconf` | What an administrator saves in the UI: the services changed in the service editor (`*.config.xml`) and the variables of the page *Configuration and environment* (`variables.properties`), owner `tomcat`, mode 0750. Set as `tl_autoconf_dir` in `context.xml`. Loaded after the configuration of the war, so it survives an upgrade and `dpkg-reconfigure`, and stays at a purge. |
| `/var/log/finanzen` | The logs of the app (owner `tomcat`, group `adm`, mode 2750 as Tomcat's own logs), see below. |

To change a setting, edit `/etc/finanzen/context.xml`: every setting is there as a complete entry, most of
them commented out with the default. Remove the comment marks and set the value. **Saving the file
deploys the app again**, Tomcat keeps running; no further command is needed. (A file that is not
well-formed is not deployed; Tomcat's log says why.) A setting there wins over the same one in the UI,
which then cannot change it. Services and the variables without an entry are set in the UI.

### Logging

The app writes into `/var/log/finanzen`, its own directory, and nothing to the console, so its lines
are not in Tomcat's journal (`journalctl -u tomcat10`), which it shares with the other applications:

| File | Content | Rotation |
| --- | --- | --- |
| `finanzen.log` | The log of the app (level `info`), from the first line of its start. | At midnight into `finanzen-<YYYY-mm-dd>.log.gz`; the newest 14 are kept. |
| `scheduler.log` | The engine's scheduler and its tasks. | At 1 MB into `scheduler.<n>.log`; five are kept. |
| `memory.log` | The memory observer. | At 1 MB into `memory.<n>.log`; five are kept. |

log4j rolls the files itself (no logrotate: log4j keeps the file open, `copytruncate` would lose
lines). The directory is the engine's log directory, the alias `%LOG_PATH%`, set to
`/var/log/finanzen` by `tl_log_dir` of `context.xml` (the engine's default would be
`/var/lib/finanzen/logs`): the log viewer of the administration lists and downloads the same files. Two
files of the deploy aspect `deploy/debian` write there: `WEB-INF/conf/logging/default.xml`,
which TopLogic loads at startup in place of the engine's file of that name (console and
`top-logic.*.log`), and `WEB-INF/classes/log4j2.xml` for the first moments before it, with the
directory written literally, as log4j reads it before the aliases exist. `bin/build-deb.sh` checks
that `context.xml`, both files and the systemd drop-in name the same directory. An upgrade appends to the
same file; `apt purge` deletes the directory. Tomcat's own messages about the app (deployment,
undeployment) stay in Tomcat's log (`/var/log/tomcat10`, the journal).

### Database and secrets

The war of the package uses the engine's H2 connection pool (`db-h2.xml`): the database file is
`h2_name` of `context.xml`, its password the named secret `h2_passwd`. TopLogic 8 ships no default
for it (a development database is created without password); the package generates one, 24 random
characters, into `/var/lib/finanzen/secrets/h2_passwd`, and the first start creates the database with
it. The database opens only with that password: a copy of the database needs a copy of that file.

## Reverse proxy

TLS and a public host name belong to a reverse proxy in front of Tomcat on the same host:
`/usr/share/doc/finanzen/nginx-finanzen.conf` is an example for nginx (`X-Forwarded-*`, no buffering
for the event stream of the UI, upload size). The context `/etc/finanzen/context.xml` has Tomcat's
`RemoteIpValve`, which takes the client's address, scheme and host from the `X-Forwarded-For`,
`X-Forwarded-Proto` and `X-Forwarded-Host` headers of a proxy connecting from the loopback interface
only; from any other address the headers are ignored. A proxy on another host needs its address in
the valve's `internalProxies`. Set `tl_host` there to the public address. External agents send files to one-time addresses below
`/finanzen/mcp-upload/`, built from that address; the example does not log them, because the address
contains its secret (valid for 15 minutes and one file). Tomcat listens on all interfaces at port 8080 unless
its `server.xml` says otherwise; that is Tomcat's configuration, not the package's.

## Upgrading

`sudo apt update && sudo apt upgrade` (or `apt install` of a newer package) stops the app, not
Tomcat, and backs up the database first; the settings and the data stay, and the new version migrates
the database at its start:

1. `preinst` takes the context descriptor `/etc/tomcat10/Catalina/localhost/finanzen.xml` away
   (a link, parked in `/var/lib/finanzen/.upgrade/`). Tomcat undeploys the app, which closes the database;
   the script waits until no process holds `/var/lib/finanzen/h2.mv.db` open (at most 5 minutes) and
   until Tomcat has removed its unpacked copy of the old war.
2. It copies the database, gzip-compressed, to
   `/var/lib/finanzen/backup/h2-<old version>-<YYYYmmdd-HHMMSS>.mv.db.gz` (owner `tomcat`, mode 0640)
   and keeps the newest five backups.
3. dpkg unpacks the new war; `postinst` creates the link again, and the running Tomcat deploys
   the new version.

The first upgrade from a package that kept the settings saved in the UI in the unpacked copy moves
them to `/var/lib/finanzen/autoconf` and names each file. A changed service whose configuration the war
ships itself (`WEB-INF/autoconf`, e.g. the MCP server) is not taken over but kept as
`<service>.config.xml.old`: the old file repeats the war's configuration and would keep the app from
starting. Make that change again in the service editor. If the app does not start after an upgrade and
the log names a file of `/var/lib/finanzen/autoconf`, move that file away and run
`dpkg-reconfigure finanzen`.

If the app does not stop in time, or the backup fails (disk full), the upgrade is aborted with the
reason and the old version is deployed again (`postrm abort-upgrade` restores the descriptor as
well). Stopping Tomcat (`systemctl stop tomcat10`) and repeating the upgrade then backs up the closed
database without waiting. Only the database is backed up, not the documents in
`/var/lib/finanzen/var`.

`context.xml` is a conffile: an upgrade whose package changes it and finds it changed by the
administrator asks as dpkg does for every conffile; `apt-get -o Dpkg::Options::=--force-confold`
keeps it without asking.

### From a package with `finanzen.env`

Older packages kept the settings in `/etc/finanzen/finanzen.env` and the generated passwords in
`secrets.env`. The password of the database moves to `/var/lib/finanzen/secrets/h2_passwd` by itself, and
a `finanzen.env` that was never changed is deleted: nothing is left to do.

A changed `finanzen.env` stays as `finanzen.env.dpkg-bak`, and **the app is installed but not deployed**
until it is gone, so that it never runs without a setting the administrator had made. The upgrade names
the settings to transfer (never their values):

1. Settings: in `/etc/finanzen/context.xml`, uncomment the entry of the name and set the value; copy an
   entry for a name the file does not have.
2. Secrets (passwords, keys): write each into a file of its name in `/var/lib/finanzen/secrets` (owner
   `tomcat`, mode 0600), replacing an existing one.
3. Delete the old file, then `sudo dpkg-reconfigure finanzen`.

The same applies to `secrets.env` when something was added to it; it then keeps only that.

To go back to such an older package, give it the password of the database first; it would otherwise
generate one that does not fit:

```bash
sudo sh -c 'umask 077; echo "h2_passwd=$(cat /var/lib/finanzen/secrets/h2_passwd)" > /etc/finanzen/secrets.env'
```

To go back to a backup: take the app away
(`mv /etc/tomcat10/Catalina/localhost/finanzen.xml /root/`), wait until it is undeployed, restore the
file (`gunzip -c <backup> > /var/lib/finanzen/h2.mv.db`, owner `tomcat`), and put the descriptor
back. A backup is opened by the version named in its name (`apt install finanzen=<version>`, as long
as the repository still holds it) or a newer one.

## Removing

- `sudo apt remove finanzen` undeploys the app: `prerm` takes the descriptor away and waits (at most
  5 minutes) until the app has closed the database and Tomcat has removed its unpacked copy, before
  the war is deleted. The settings, the passwords, the data and the logs stay; installing the package
  again continues with them.
- `sudo apt purge finanzen` also deletes the settings (`/etc/finanzen`), the logs
  (`/var/log/finanzen`) and all secrets but the password of the database.
- **The data in `/var/lib/finanzen` are never deleted by the package**: the database with its password
  (`secrets/h2_passwd`), its backups, the documents and the settings of the UI (`autoconf`). A later
  installation uses the database again; the accounts keep their passwords. Delete the directory by hand
  to remove the data.

## Building locally

In the repository root (Maven 3.8.9 or newer, Java 21, `dpkg-deb`, `python3`):

```bash
mvn package -Pdebian -DskipTests=false   # the tested app; target/finanzen-<version>-app.war of the profile debian
bin/build-deb.sh                         # target/finanzen_<version>_all.deb
```

The profile `debian` of `pom.xml` builds a war of its own: the deploy aspect `deploy/debian` selects
the H2 connection pool (`db-h2.xml`) instead of the container's JNDI data source that the engine adds
to every war (`tl.app.metaConfAddons.db`), leaves out the development settings of `deploy/local`
(the database in `./tmp`, the developer's secrets folder, the debug switches, the dump of missing
resources), brings the logging described above, and puts the H2 driver into
`WEB-INF/lib`. `mvn package` does not write to `~/.m2`.

`bin/build-deb.sh` refuses a war that is not the one of the profile (no H2 driver, another
`metaConf.txt`, another log directory), a `context.xml` that is not well-formed, lacks a path or a
variable of the app's configuration or holds a secret, and a war containing personal data
(`fixtures/`, `tmp/`, `tmp.bak-*`, an H2 database file, a CSV file, a PDF outside the engine's own
folders). The package contains the war, the systemd drop-in, the settings and
the files of `/usr/share/doc/finanzen`, nothing else: check with `dpkg-deb --contents`.

Without a tag on `HEAD` the package version names the commit with its time in UTC:
`1.0~git20261207184959.49aef02` for the app version `1.0-SNAPSHOT`, older than a later release `1.0`
or `1.0.0`, and two snapshots ordered by their time. With a tag `vX.Y.Z` on `HEAD` the version is
`X.Y.Z`, and the script refuses to build when `pom.xml` has another version.

`bin/apt-repo.sh <site dir> <release dir>` builds the repository from the packages of a directory,
signed with the only secret key of the GnuPG keyring (or `$APT_SIGNING_KEY_ID`), its passphrase in
`$APT_SIGNING_PASSPHRASE`; it needs `apt-ftparchive` (`apt-utils`) and `gpg`.

## Releasing

A release is a tag `vX.Y.Z` on the commit of `master` whose `pom.xml` has the version `X.Y.Z` (the
convention of E-Home):

```bash
# 1. The release commit: <version>X.Y.Z</version> of the artifact finanzen in pom.xml
#    (the line directly after <artifactId>finanzen</artifactId>).
git commit -am "Release X.Y.Z." && git tag vX.Y.Z
# 2. The next development version: <version>X.(Y+1).0-SNAPSHOT</version>
git commit -am "Version X.(Y+1).0-SNAPSHOT after the release X.Y.Z."
git push origin master vX.Y.Z
```

The tag starts the workflow `.github/workflows/debian-package.yml`:

1. Job `deb`: checks that the tag names the version of `pom.xml`, builds and tests the app
   (`mvn -B -Pdebian -DskipTests=false verify`), builds the package (`bin/build-deb.sh`, version
   `X.Y.Z`), uploads it as the artifact `finanzen-deb` of the run and publishes the GitHub release
   `vX.Y.Z` with the package as its asset and generated notes.
2. Job `apt`: imports the signing key of the repository secrets `APT_SIGNING_KEY` (the secret key,
   armored or base64) and `APT_SIGNING_PASSPHRASE`, downloads the packages of the newest two GitHub
   releases (the source of truth; the release the run has just made is among them) and builds the
   whole site with `bin/apt-repo.sh`: it writes the indexes with `apt-ftparchive` (`binary-all` and,
   identical, `binary-amd64` and `binary-arm64`), signs `Release` (`InRelease`, `Release.gpg`),
   publishes the public key beside it (`finanzen-archive-keyring.gpg`, `.asc`) with an `index.html`
   naming its fingerprint, verifies the signatures, and deploys the site with `actions/deploy-pages`.

The workflow also starts by hand (`workflow_dispatch`): on a branch it only builds the package as an
artifact of the run (`gh run download <run> -n finanzen-deb`), on a tag it does the same as the push
of the tag. A push to `master` does the same as a run by hand there; it also keeps the Maven cache
that the build of a release reads.

What the repository must provide:

- **Pages source "GitHub Actions"** (Settings › Pages › Build and deployment). The site is never a
  branch: a package (about 140 MB) is above the 100 MB of a file in git.
- **The environment `github-pages` must admit the tags `v*`** (Settings › Environments ›
  `github-pages` › Deployment branches and tags: add a rule of the kind "tag" with the pattern
  `v*`). GitHub creates the environment admitting only the default branch; without the rule the job
  `apt` of a tag is rejected before it starts, after the release was already made (add the rule and
  re-run the job).
- The secrets `APT_SIGNING_KEY` and `APT_SIGNING_PASSPHRASE`.

Pages replaces the whole site with every deployment, which is why only a release updates the
repository and why it holds the newest two packages (a Pages site holds at most 1 GB). Runs deploy
one after the other (concurrency group `apt-repository`). Pages takes only the first deployment of a
commit: a second one reports success and changes nothing. A release whose job `apt` failed is
published by re-running that job, or the workflow by hand on the tag, after the cause is fixed (an
existing release keeps its package: a published version never changes its content); a release whose
build was wrong gets a new version, not a moved tag.

## Verified

In a Debian 13 container with `tomcat10` and OpenJDK 21, Tomcat started by hand (no systemd), with a
second application (Tomcat's ROOT) in the same Tomcat (2026-12-07, package
`1.0~git20261207184959.49aef02`): the installation from a file and from a signed repository
(`apt-get update`, `apt-get install finanzen` with `signed-by`), the first start on a new database
with the generated password (the database refuses another one; "Initial password for 'root' set up
from environment variable"), the logs in `/var/log/finanzen` and none of the app's lines on Tomcat's
console, an upgrade (the backup, the same database), `dpkg-reconfigure` with a changed setting, the
removal and a second installation, the purge and an installation on the kept data. Tomcat kept its
process and its ROOT application throughout.

In a Debian 13 container with systemd and a running `tomcat10`, time zone west of the build machine
(2026-12-24): the installation into the running Tomcat (`systemctl bind`, no restart), and the settings
saved in the UI. A configuration variable and two services changed with the package before
`/var/lib/finanzen/autoconf`, then the upgrade: the variable and the service without a configuration in
the war stay in effect, the MCP server (with one) is kept as `.old`, no unchanged file is copied.
Changed again, all three stay in effect through `dpkg-reconfigure` and another upgrade. A fresh
installation creates the folder and the UI saves into it.

In three such containers with Tomcat's ROOT as second application (2026-12-24), the move of the settings
to `/etc/finanzen/context.xml`: an upgrade with an unchanged `finanzen.env` without any manual step
(database, secrets and settings of the UI in effect, both old files gone); with a changed one (a host, a
secret, a variable the package does not know) the app is not deployed, not after a second
`dpkg-reconfigure` either, and runs with all three after the steps of the message; an upgrade failing
at the backup leaves the old version running; saving `context.xml` deploys the app; a changed
`context.xml` survives the next upgrade; a fresh installation with the password from the log, the
removal, the purge and an installation on the kept data; going back to an older package and forward
again. Tomcat kept its process and its ROOT application throughout.

Not verified: the run of the workflow on GitHub with the real signing key.
