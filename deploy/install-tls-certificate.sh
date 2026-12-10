#!/bin/sh
# acme.sh deploy callback: validate staged PEM files, then publish to the watched directory.
set -eu
umask 077
domain=${1:?Usage: install-tls-certificate.sh DOMAIN STAGING TARGET [UID GID]}
staging=${2:?Supply staging directory}
target=${3:?Supply watched certificate directory}
owner=${4:-10001}
group=${5:-10001}
openssl x509 -in "$staging/fullchain.pem" -noout -checkend 86400 >/dev/null
# Some OpenSSL versions exit successfully even when -checkhost reports a mismatch.
openssl x509 -in "$staging/fullchain.pem" -noout -checkhost "$domain" | grep -F 'does match certificate' >/dev/null
cert_pub=$(openssl x509 -in "$staging/fullchain.pem" -pubkey -noout | openssl pkey -pubin -outform DER | openssl dgst -sha256)
key_pub=$(openssl pkey -in "$staging/privkey.pem" -pubout -outform DER | openssl dgst -sha256)
[ "$cert_pub" = "$key_pub" ] || { echo 'Certificate/key mismatch' >&2; exit 1; }
install -d -m 0750 -o "$owner" -g "$group" "$target"
install -m 0640 -o "$owner" -g "$group" "$staging/privkey.pem" "$target/privkey.pem.new"
install -m 0640 -o "$owner" -g "$group" "$staging/fullchain.pem" "$target/fullchain.pem.new"
mv -f "$target/privkey.pem.new" "$target/privkey.pem"
mv -f "$target/fullchain.pem.new" "$target/fullchain.pem"
echo 'Validated PEM pair installed; Spring reloads after its file watcher quiet period.'
