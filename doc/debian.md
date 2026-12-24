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
sudo grep tl_initial_password /etc/finanzen/secrets.env
```

A downloaded package (a release asset, or the artifact `finanzen-deb` of a workflow run) installs
with `sudo apt install ./finanzen_<version>_all.deb`.

The app is at `http://<host>:8080/finanzen/view/`. Log in as `root` with the password of
`/etc/finanzen/secrets.env` (`tl_initial_password`): the package generates it at the first
installation, 16 random characters, and the engine applies it only when the database is created at
the first start (about 20 seconds). There is no default password. Change it in the application
afterwards; the line in `secrets.env` then has no meaning any more.

**The package never restarts Tomcat**, neither at the installation nor at an upgrade, a change of the
settings or the removal: other applications of the same Tomcat keep running. The app is deployed by
writing its context descriptor into the directory Tomcat watches (`autoDeploy`, Debian's default) and
undeployed by taking it away. And **nothing of Finanzen reaches the JVM**: its settings are JNDI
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
| `/etc/tomcat10/Catalina/localhost/finanzen.xml` | Tomcat's context `/finanzen` with the settings as `<Environment name="tl/...">` entries, written by `postinst` from the template `/usr/share/finanzen/tomcat/finanzen.xml`, `finanzen.env` and `secrets.env` (mode 0640, `root:tomcat`: it holds the passwords). Edits in it are lost at the next `dpkg-reconfigure` or upgrade. Writing it deploys the app in the running Tomcat. |
| `/usr/lib/systemd/system/tomcat10.service.d/finanzen.conf` | Write access to the data and the log from Tomcat's next start (`ReadWritePaths`); nothing else. |
| `/etc/finanzen/finanzen.env` | The settings (lines `name=value`), a conffile of the package (mode 0640, readable by root only). Active: `tl_storage_path`, `h2_name`; commented: `tl_host` (the public address behind a reverse proxy). Further TopLogic settings go there too; `bin/build-deb.sh` refuses to build when a `${env:tl_...}` variable of the app's configuration has no line. Tomcat never reads this file. |
| `/etc/finanzen/secrets.env` | The generated passwords, `h2_passwd` (of the database) and `tl_initial_password` (of `root`), written once by `postinst` at the first installation (mode 0640, `root:tomcat`); not a conffile, as they differ per installation. A name set in `finanzen.env` wins. Nothing secret is in the package. |
| `/var/lib/finanzen` | The data (owner `tomcat`, mode 0750): the database `h2.mv.db`, the uploaded documents (`var/`), the backups of the upgrades (`backup/`). |
| `/var/lib/finanzen/secrets` | The secrets set on the page *Administration › System › Secrets*: one file per secret, mode 0600, the directory owner `tomcat`, mode 0700. The secret store of the deploy aspect (`WEB-INF/conf/finanzen-debian.config.xml`) asks the environment first (the entries of `finanzen.env` and `secrets.env`), then this directory. |
| `/var/lib/finanzen/autoconf` | What an administrator saves in the UI: the services changed in the service editor (`*.config.xml`) and the variables of the page *Configuration and environment* (`variables.properties`), owner `tomcat`, mode 0750. Fixed as `tl_autoconf_dir` in the context descriptor (a line of that name in `finanzen.env` is ignored). Loaded after the configuration of the war, so it survives an upgrade and `dpkg-reconfigure`, and stays at a purge. |
| `/var/log/finanzen` | The logs of the app (owner `tomcat`, group `adm`, mode 2750 as Tomcat's own logs), see below. |

After a change of `finanzen.env` (or `secrets.env`): `sudo dpkg-reconfigure finanzen`. It stops the
app, backs up the database as an upgrade does, and deploys the app again with the new settings;
Tomcat keeps running.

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
`/var/log/finanzen` by `WEB-INF/conf/finanzen-debian.xml` of the deploy aspect `deploy/debian` (the
engine's default would be `/var/lib/finanzen/logs`): the log viewer of the administration lists and
downloads the same files. Two files of that aspect write there: `WEB-INF/conf/logging/default.xml`,
which TopLogic loads at startup in place of the engine's file of that name (console and
`top-logic.*.log`), and `WEB-INF/classes/log4j2.xml` for the first moments before it, with the
directory written literally, as log4j reads it before the aliases exist. `bin/build-deb.sh` checks
that the alias, both files and the systemd drop-in name the same directory. An upgrade appends to the
same file; `apt purge` deletes the directory. Tomcat's own messages about the app (deployment,
undeployment) stay in Tomcat's log (`/var/log/tomcat10`, the journal).

### Database and secrets

The war of the package uses the engine's H2 connection pool (`db-h2.xml`): the database file is
`h2_name` of `finanzen.env`, its password the named secret `h2_passwd`. TopLogic 8 ships no default
for it (a development database is created without password); the package generates one, 24 random
characters, into `secrets.env`, and the first start creates the database with it. The database opens
only with that password: keep `secrets.env` with a copy of `/var/lib/finanzen`.

## Reverse proxy

TLS and a public host name belong to a reverse proxy in front of Tomcat on the same host:
`/usr/share/doc/finanzen/nginx-finanzen.conf` is an example for nginx (`X-Forwarded-*`, no buffering
for the event stream of the UI, upload size). The context `finanzen.xml` has Tomcat's
`RemoteIpValve`, which takes the client's address, scheme and host from the `X-Forwarded-For`,
`X-Forwarded-Proto` and `X-Forwarded-Host` headers of a proxy connecting from the loopback interface
only; from any other address the headers are ignored. A proxy on another host needs its address in
the valve's `internalProxies` of the template `packaging/debian/finanzen.xml` (the context is
rewritten by every upgrade and every `dpkg-reconfigure`). Set `tl_host` in `finanzen.env` to the
public address (`dpkg-reconfigure finanzen`). External agents send files to one-time addresses below
`/finanzen/mcp-upload/`, built from that address; the example does not log them, because the address
contains its secret (valid for 15 minutes and one file). Tomcat listens on all interfaces at port 8080 unless
its `server.xml` says otherwise; that is Tomcat's configuration, not the package's.

## Upgrading

`sudo apt update && sudo apt upgrade` (or `apt install` of a newer package) stops the app, not
Tomcat, and backs up the database first; the settings and the data stay, and the new version migrates
the database at its start:

1. `preinst` takes the context descriptor `/etc/tomcat10/Catalina/localhost/finanzen.xml` away
   (parked in `/var/lib/finanzen/.upgrade/`). Tomcat undeploys the app, which closes the database;
   the script waits until no process holds `/var/lib/finanzen/h2.mv.db` open (at most 5 minutes) and
   until Tomcat has removed its unpacked copy of the old war.
2. It copies the database, gzip-compressed, to
   `/var/lib/finanzen/backup/h2-<old version>-<YYYYmmdd-HHMMSS>.mv.db.gz` (owner `tomcat`, mode 0640)
   and keeps the newest five backups.
3. dpkg unpacks the new war; `postinst` writes the descriptor again, and the running Tomcat deploys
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

`finanzen.env` is a conffile: an upgrade whose package changes it and finds it changed by the
administrator asks as dpkg does for every conffile; `apt-get -o Dpkg::Options::=--force-confold`
keeps it without asking. The passwords are not in it, so neither choice touches them.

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
- `sudo apt purge finanzen` also deletes the settings (`/etc/finanzen`), the secrets set in the
  application (`/var/lib/finanzen/secrets`) and the logs (`/var/log/finanzen`).
- **The data in `/var/lib/finanzen` are never deleted by the package**: the database, its backups
  and the documents are the bookkeeping. A purge keeps the password of the database beside it
  (`/var/lib/finanzen/h2_passwd.purged`, readable by root only), and a later installation takes it
  from there and uses the database again; the accounts keep their passwords, the new
  `tl_initial_password` is not applied. Delete the directory by hand to remove the data.

## Building locally

In the repository root (Maven 3.8.9 or newer, Java 21, `dpkg-deb`):

```bash
mvn package -Pdebian -DskipTests=false   # the tested app; target/finanzen-<version>-app.war of the profile debian
bin/build-deb.sh                         # target/finanzen_<version>_all.deb
```

The profile `debian` of `pom.xml` builds a war of its own: the deploy aspect `deploy/debian` selects
the H2 connection pool (`db-h2.xml`) instead of the container's JNDI data source that the engine adds
to every war (`tl.app.metaConfAddons.db`), leaves out the development settings of `deploy/local`
(the database in `./tmp`, the developer's secrets folder, the debug switches, the dump of missing
resources), brings the logging and the secret store described above, and puts the H2 driver into
`WEB-INF/lib`. `mvn package` does not write to `~/.m2`.

`bin/build-deb.sh` refuses a war that is not the one of the profile (no H2 driver, another
`metaConf.txt`, another log directory or secret store) and a war containing personal data
(`fixtures/`, `tmp/`, `tmp.bak-*`, an H2 database file, a CSV file, a PDF outside the engine's own
folders). The package contains the war, the context template, the systemd drop-in, the settings and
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
of the tag. A push to `master` does not start it.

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

Not verified: the run of the workflow on GitHub with the real signing key.
