#!/bin/sh
# Builds the Debian package of Finanzen from the war of the profile "debian":
#
#   mvn package -Pdebian           # target/finanzen-<pom version>-app.war with H2, data in /var/lib/finanzen
#   bin/build-deb.sh [version]     # target/finanzen_<version>_all.deb
#
# Without a version argument: the tag vX.Y.Z on HEAD gives X.Y.Z and must be the version of pom.xml,
# otherwise the app's version from pom.xml with the commit (1.0~git20261207185012.49aef02 for
# 1.0-SNAPSHOT). The package runs the war in Debian's Tomcat 10 (packaging/debian, doc/debian.md).
set -e

ROOT=$(cd "$(dirname "$0")/.." && pwd)
SRC="$ROOT/packaging/debian"
OUT="$ROOT/target"
POM_VERSION=$(grep -m1 -A1 '<artifactId>finanzen</artifactId>' "$ROOT/pom.xml" \
	| sed -n 's:.*<version>\(.*\)</version>.*:\1:p')
if [ -z "$POM_VERSION" ]; then
	echo "No version of the artifact finanzen in $ROOT/pom.xml" >&2
	exit 1
fi
WAR="$OUT/finanzen-$POM_VERSION-app.war"

if [ ! -f "$WAR" ]; then
	echo "Missing $WAR: build it with mvn package -Pdebian" >&2
	exit 1
fi
LIST=$(unzip -Z1 "$WAR")
if ! echo "$LIST" | grep -qx 'WEB-INF/lib/h2.jar'; then
	echo "$WAR is not the war of the profile debian (no H2 driver): mvn package -Pdebian" >&2
	exit 1
fi

# The configuration of the war: the deploy aspect debian and nothing of a development start (the
# H2 of ./tmp, the developer's secrets folder, the debug switches, the dump of missing resources).
META=$(unzip -p "$WAR" WEB-INF/conf/metaConf.txt | tr -d '\r')
for name in db-h2.xml; do
	if ! echo "$META" | grep -qx "$name"; then
		echo "$WAR: WEB-INF/conf/metaConf.txt does not list $name (deploy aspect debian): mvn package -Pdebian" >&2
		exit 1
	fi
done
if echo "$META" | grep -E '^(devel-.*|enable-debug\.xml|db-jndi\.xml)$'; then
	echo "$WAR: WEB-INF/conf/metaConf.txt lists the development or JNDI configuration above: mvn package -Pdebian" >&2
	exit 1
fi

# No personal data: the sample bank documents, a developer database or its backups never belong to
# the package (fixtures/, tmp/, tmp.bak-*, an H2 file, a PDF or CSV outside the engine's own folders).
PRIVATE=$(echo "$LIST" | grep -E '(^|/)(fixtures|tmp|tmp\.bak-[^/]*)/|\.(mv|trace|lock)\.db$|\.csv$' || true)
PRIVATE="$PRIVATE$(echo "$LIST" | grep -E '\.pdf$' | grep -vE '^(doc|html/pdfjs)/' || true)"
if [ -n "$PRIVATE" ]; then
	echo "$WAR contains files that must not be packaged:" >&2
	echo "$PRIVATE" >&2
	exit 1
fi

# The context descriptor the administrator edits (/etc/finanzen/context.xml): well-formed as shipped and
# with every commented entry uncommented, no name twice, the paths of the package, no secret, and an
# entry, active or commented out, for every variable (${env:tl_...}) of the app's own configuration.
python3 - "$SRC/context.xml" "$ROOT/src/main/webapp/WEB-INF" <<'END' >&2
import pathlib, re, sys
import xml.etree.ElementTree as ET

path, web_inf = sys.argv[1:]
text = open(path, encoding="utf-8").read()
SECRET = re.compile(r"passw|api_key|token|secret(?!s_dir$)")

def entries(xml, state):
    try:
        root = ET.fromstring(xml.encode("utf-8"))
    except ET.ParseError as ex:
        sys.exit(f"{path} is not well-formed ({state}): {ex}")
    return [(e.get("name"), e.get("value")) for e in root.iter("Environment")]

active = dict(entries(text, "as shipped"))
every = [name for name, _ in entries(
    re.sub(r"<!--\s*(<Environment\b.*?/>)\s*-->", r"\1", text, flags=re.S), "all entries uncommented")]
problems = [f"{name} occurs twice" for name in sorted({n for n in every if every.count(n) > 1})]
problems += [f"{name} is a secret" for name in every if SECRET.search(name)]
for name, value in {
    "tl_storage_path": "/var/lib/finanzen",
    "h2_name": "/var/lib/finanzen/h2;DB_CLOSE_ON_EXIT=FALSE",
    "tl_autoconf_dir": "/var/lib/finanzen/autoconf",
    "tl_secrets_dir": "/var/lib/finanzen/secrets",
    "tl_log_dir": "/var/log/finanzen",
}.items():
    if active.get("tl/" + name) != value:
        problems.append(f"{name} is not set to {value}")
used = set()
for file in pathlib.Path(web_inf).rglob("*"):
    if file.is_file():
        used |= set(re.findall(r"\$\{env:(tl_\w+)", file.read_text(encoding="utf-8", errors="ignore")))
problems += [f"no entry for {name}, a variable of the app's configuration"
    for name in sorted(used) if not SECRET.search(name) and "tl/" + name not in every]
if problems:
    sys.exit("\n".join(f"{path}: {problem}" for problem in problems))
END

# The log directory is tl_log_dir of context.xml (checked above), which the engine's log viewer lists and the
# logging configuration writes to; the early log4j configuration and the systemd drop-in name it, too.
LOG_DIR=/var/log/finanzen
if ! unzip -p "$WAR" WEB-INF/conf/logging/default.xml | grep -q '<Property name="dir">%LOG_PATH%</Property>' \
		|| ! unzip -p "$WAR" WEB-INF/classes/log4j2.xml | grep -q "<Property name=\"dir\">$LOG_DIR</Property>" \
		|| ! grep -q "^ReadWritePaths=.*$LOG_DIR/" "$SRC/tomcat10-finanzen.conf"; then
	echo "$WAR: the log directory is not $LOG_DIR in logging/default.xml (%LOG_PATH%), log4j2.xml and tomcat10-finanzen.conf" >&2
	exit 1
fi

VERSION="$1"
if [ -z "$VERSION" ]; then
	TAG=$(git -C "$ROOT" describe --tags --exact-match --match 'v[0-9]*' 2>/dev/null || true)
	if [ -n "$TAG" ]; then
		VERSION=${TAG#v}
		# A release is built from the commit whose pom.xml has the released version (doc/debian.md
		# "Releasing"): the war names it in its version information.
		if [ "$POM_VERSION" != "$VERSION" ]; then
			echo "The tag $TAG is on a commit whose pom.xml has the version $POM_VERSION, not $VERSION" >&2
			exit 1
		fi
	else
		# The commit time in UTC, to the second: two snapshots of one day are ordered by it, not by
		# the hash.
		COMMIT=$(TZ=UTC0 git -C "$ROOT" log -1 --format='%cd.%h' --date=format-local:%Y%m%d%H%M%S)
		VERSION="${POM_VERSION%-SNAPSHOT}~git$COMMIT"
	fi
fi

STAGE="$OUT/deb"
rm -rf "$STAGE"
install -d "$STAGE/DEBIAN"
install -D -m 0644 "$WAR" "$STAGE/usr/share/finanzen/finanzen.war"
install -D -m 0644 "$SRC/nginx-finanzen.conf" "$STAGE/usr/share/doc/finanzen/nginx-finanzen.conf"
install -D -m 0644 "$SRC/copyright" "$STAGE/usr/share/doc/finanzen/copyright"
# The changelog of the package names its version; what changed is in the notes of the GitHub release.
{
	echo "finanzen ($VERSION) stable; urgency=medium"
	echo
	echo "  * Release notes: https://github.com/haumacher/finanzen/releases"
	echo
	echo " -- Bernhard Haumacher <bhu@top-logic.com>  $(git -C "$ROOT" log -1 --format=%cD)"
} | gzip -9 -n > "$STAGE/usr/share/doc/finanzen/changelog.gz"
chmod 0644 "$STAGE/usr/share/doc/finanzen/changelog.gz"
install -D -m 0644 "$SRC/tomcat10-finanzen.conf" "$STAGE/usr/lib/systemd/system/tomcat10.service.d/finanzen.conf"
# The settings: a conffile (dpkg asks at an upgrade when the administrator changed it). Tomcat reads it
# through the link postinst creates; it holds no secret.
install -D -m 0644 "$SRC/context.xml" "$STAGE/etc/finanzen/context.xml"
echo /etc/finanzen/context.xml > "$STAGE/DEBIAN/conffiles"
install -m 0755 "$SRC/preinst" "$SRC/postinst" "$SRC/prerm" "$SRC/postrm" "$STAGE/DEBIAN/"
SIZE=$(du -sk --exclude=DEBIAN "$STAGE" | cut -f1)
sed -e "s/@VERSION@/$VERSION/" -e "s/@SIZE@/$SIZE/" "$SRC/control" > "$STAGE/DEBIAN/control"

DEB="$OUT/finanzen_${VERSION}_all.deb"
dpkg-deb --root-owner-group -Zgzip --build "$STAGE" "$DEB" >&2
echo "$DEB"
