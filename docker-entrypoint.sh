#!/bin/sh
set -e

PORT_NUM="${PORT:-8080}"
QR_DIR_VAL="${QR_DIR:-qrs}"
mkdir -p "$QR_DIR_VAL"

if [ -n "$DB_URL" ]; then
  DB_ENABLED_VAL="${DB_ENABLED:-true}"
else
  DB_ENABLED_VAL="${DB_ENABLED:-false}"
fi

cat > /app/config.properties <<EOF
db.habilitada=${DB_ENABLED_VAL}
db.url=${DB_URL:-jdbc:mysql://localhost:3306/lnv_turnodigital?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=America/Lima}
db.usuario=${DB_USER:-root}
db.clave=${DB_PASS:-}
server.puerto=${PORT_NUM}
qr.carpeta=${QR_DIR_VAL}
EOF

exec java \
  -Djava.awt.headless=true \
  -Dfile.encoding=UTF-8 \
  -Dstdout.encoding=UTF-8 \
  -Dstderr.encoding=UTF-8 \
  -cp "out:lib/*" \
  com.lnv.turnodigital.ServidorWebTurnoDigital "$PORT_NUM"
