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
for name in db-h2.xml finanzen-debian.xml; do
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

# The log directory: the alias %LOG_PATH%, which the engine's log viewer lists and the logging
# configuration writes to, is /var/log/finanzen, the directory of the early log4j configuration and
# of the package's systemd drop-in.
LOG_ALIAS=$(unzip -p "$WAR" WEB-INF/conf/finanzen-debian.xml | sed -n 's:.*<entry name="%LOG_PATH%" value="\([^"]*\)".*:\1:p')
if [ "$LOG_ALIAS" != /var/log/finanzen ] \
		|| ! unzip -p "$WAR" WEB-INF/conf/logging/default.xml | grep -q '<Property name="dir">%LOG_PATH%</Property>' \
		|| ! unzip -p "$WAR" WEB-INF/classes/log4j2.xml | grep -q "<Property name=\"dir\">$LOG_ALIAS</Property>" \
		|| ! grep -q "^ReadWritePaths=.*$LOG_ALIAS/" "$SRC/tomcat10-finanzen.conf"; then
	echo "$WAR: the log directory is not /var/log/finanzen in %LOG_PATH% (WEB-INF/conf/finanzen-debian.xml), logging/default.xml, log4j2.xml and tomcat10-finanzen.conf" >&2
	exit 1
fi

# The secrets: the secret store of the package is the environment, then the writable directory
# /var/lib/finanzen/secrets that postinst creates.
STORES=$(unzip -p "$WAR" WEB-INF/conf/finanzen-debian.config.xml | tr -d '\r\n\t ' \
	| sed -n 's:.*<stores>\(.*\)</stores>.*:\1:p')
if [ "$STORES" != '<env-store/><directory-storedirectory="/var/lib/finanzen/secrets"/>' ]; then
	echo "$WAR: the secret store is not the environment followed by /var/lib/finanzen/secrets (WEB-INF/conf/finanzen-debian.config.xml)" >&2
	exit 1
fi

# The settings saved in the UI go to the data directory, not to Tomcat's unpacked copy of the war, which
# every deployment deletes.
if ! grep -q '<Environment name="tl/tl_autoconf_dir" value="/var/lib/finanzen/autoconf" ' "$SRC/finanzen.xml"; then
	echo "$SRC/finanzen.xml does not set tl/tl_autoconf_dir to /var/lib/finanzen/autoconf: settings saved in the UI would be lost at an upgrade" >&2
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

# Every configuration variable of the app (${env:tl_...} in its configuration) has its line in the
# settings the package ships, commented out with its note.
MISSING=
for name in $(grep -rhoE '\$\{env:tl_[A-Za-z0-9_]+' "$ROOT/src/main/webapp/WEB-INF" | sed 's/^\${env://' | sort -u); do
	if ! grep -qE "^#?$name=" "$SRC/finanzen.env"; then
		MISSING="$MISSING $name"
	fi
done
if [ -n "$MISSING" ]; then
	echo "Settings without a line in $SRC/finanzen.env:$MISSING" >&2
	exit 1
fi

STAGE="$OUT/deb"
rm -rf "$STAGE"
install -d "$STAGE/DEBIAN"
install -D -m 0644 "$WAR" "$STAGE/usr/share/finanzen/finanzen.war"
install -D -m 0644 "$SRC/finanzen.xml" "$STAGE/usr/share/finanzen/tomcat/finanzen.xml"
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
# The settings: a conffile (dpkg asks at an upgrade when the administrator changed it), readable by root
# only (a key may go there); the generated passwords are in /etc/finanzen/secrets.env (postinst).
install -D -m 0640 "$SRC/finanzen.env" "$STAGE/etc/finanzen/finanzen.env"
echo /etc/finanzen/finanzen.env > "$STAGE/DEBIAN/conffiles"
install -m 0755 "$SRC/preinst" "$SRC/postinst" "$SRC/prerm" "$SRC/postrm" "$STAGE/DEBIAN/"
SIZE=$(du -sk --exclude=DEBIAN "$STAGE" | cut -f1)
sed -e "s/@VERSION@/$VERSION/" -e "s/@SIZE@/$SIZE/" "$SRC/control" > "$STAGE/DEBIAN/control"

DEB="$OUT/finanzen_${VERSION}_all.deb"
dpkg-deb --root-owner-group -Zgzip --build "$STAGE" "$DEB" >&2
echo "$DEB"
