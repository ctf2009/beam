#!/bin/sh
# acme.sh deploy callback: validate staged PEM files, then publish to the watched directory.
set -eu
umask 077
staging=/opt/beam/tls-staging
target=/opt/beam/tls
openssl x509 -in "$staging/fullchain.pem" -noout -checkend 86400 >/dev/null
openssl x509 -in "$staging/fullchain.pem" -noout -checkhost beam.example.com >/dev/null
cert_pub=$(openssl x509 -in "$staging/fullchain.pem" -pubkey -noout | openssl pkey -pubin -outform DER | openssl dgst -sha256)
key_pub=$(openssl pkey -in "$staging/privkey.pem" -pubout -outform DER | openssl dgst -sha256)
[ "$cert_pub" = "$key_pub" ] || { echo 'Certificate/key mismatch' >&2; exit 1; }
install -d -m 0750 -o 10001 -g 10001 "$target"
install -m 0640 -o 10001 -g 10001 "$staging/privkey.pem" "$target/privkey.pem.new"
install -m 0640 -o 10001 -g 10001 "$staging/fullchain.pem" "$target/fullchain.pem.new"
mv -f "$target/privkey.pem.new" "$target/privkey.pem"
mv -f "$target/fullchain.pem.new" "$target/fullchain.pem"
echo 'Validated PEM pair installed; Spring reloads after its file watcher quiet period.'
