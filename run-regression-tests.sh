#!/bin/sh
set -eu
cd "$(dirname "$0")"
export IMMICH_RELAY_TLS_FIXTURE="$PWD/test-fixtures/relay"
d=$(mktemp -d)
trap 'rm -rf "$d"' EXIT
umask 077
openssl req -x509 -newkey rsa:2048 -nodes -days 2 -subj '/CN=Isolated Test CA' -keyout "$d/ca.key" -out "$d/ca.pem" -addext 'basicConstraints=critical,CA:TRUE'
openssl req -new -newkey rsa:2048 -nodes -subj '/CN=127.0.0.1' -keyout "$d/leaf.key" -out "$d/leaf.csr"
printf 'subjectAltName=IP:127.0.0.1\nextendedKeyUsage=serverAuth\n' > "$d/ext.cnf"
openssl x509 -req -in "$d/leaf.csr" -CA "$d/ca.pem" -CAkey "$d/ca.key" -CAcreateserial -days 2 -extfile "$d/ext.cnf" -out "$d/leaf.pem"
export IMMICH_RELAY_TLS_CA="$d/ca.pem" IMMICH_RELAY_TLS_LEAF="$d/leaf.pem" IMMICH_RELAY_TLS_KEY="$d/leaf.key"
export IMMICH_RELAY_PYTHON="$(command -v python3)" IMMICH_RELAY_NODE="$(command -v node)"
python3 generate-test-fixtures.py
sh gradlew --offline --no-daemon --max-workers=2 -Pdistribution=amazon -PamazonUnsignedRelease=true :app:testAmazonDebugUnitTest
