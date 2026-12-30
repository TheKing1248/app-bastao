#!/bin/sh
# Assina o APK com a chave do dono, de modo que ele atualize, sem desinstalar, o aplicativo assinado com a chave
# antiga (app/debug.keystore, que é pública). Uso: ferramentas/assinar.sh entrada.apk saida.apk chave.pk8
#
# A chave nova é chave.pk8 (PKCS #8, sem senha), e NUNCA entra no repositório; app/chave.pem é o certificado dela,
# que é público. A "linhagem" é a prova, assinada pela chave antiga, de que a nova a substitui (APK Signature Scheme
# v3). Do Android 9 em diante, vale só a chave nova, e a antiga não pode trazer o aplicativo de volta para ela.
# Até o Android 8, que não conhece a troca, o APK ainda leva a assinatura antiga.
#
# A chave antiga fica com duas capacidades: ter sido a dona dos dados instalados e a dona das permissões que o
# aplicativo declara (DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION, do androidx). Sem a segunda, o Android recusa a
# atualização com INSTALL_FAILED_DUPLICATE_PERMISSION: foi o que aconteceu com a 0.17.1.
set -eu
entrada=$1
saida=$2
chave=$3
raiz=$(cd "$(dirname "$0")/.." && pwd)
apksigner=$(ls -d "${ANDROID_HOME:?Falta ANDROID_HOME}"/build-tools/* | sort -V | tail -1)/apksigner
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
antiga="--ks $raiz/app/debug.keystore --ks-pass pass:android --ks-key-alias androiddebugkey"

# shellcheck disable=SC2086
"$apksigner" rotate --out "$tmp/linhagem" \
    --old-signer $antiga --set-rollback false --set-shared-uid false --set-auth false \
    --new-signer --key "$chave" --cert "$raiz/app/chave.pem"
# shellcheck disable=SC2086
"$apksigner" sign $antiga --next-signer --key "$chave" --cert "$raiz/app/chave.pem" \
    --lineage "$tmp/linhagem" --rotation-min-sdk-version 28 --out "$saida" "$entrada"
rm -f "$saida.idsig"

# Só serve se o Android 9 ou mais novo enxergar a chave nova, e nenhuma outra.
esperado=$(openssl x509 -in "$raiz/app/chave.pem" -outform DER | sha256sum | cut -d' ' -f1)
# O texto do apksigner muda de uma versão para outra: vale qualquer linha com o certificado de quem assinou.
conferencia=$("$apksigner" verify --min-sdk-version 28 --print-certs "$saida" 2>&1) || { echo "$conferencia" >&2; exit 1; }
visto=$(echo "$conferencia" | sed -n 's/^.*[Ss]igner.*certificate SHA-256 digest: //p' | sort -u)
if [ "$visto" != "$esperado" ]; then
    echo "$conferencia" >&2
    echo "O APK não saiu assinado com a chave nova. Usado: $apksigner" >&2
    exit 1
fi
echo "Assinado com a chave $esperado"
