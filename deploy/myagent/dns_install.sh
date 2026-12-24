#!/bin/bash
# Install the extension alongside the existing operator on the Beijing host.
set -eu
umask 077
cd "$(dirname "$0")"
base=/opt/myagent-ops
test -s "$base/sign.key"
test -d "$base/run"
test -d deps/tencentcloud
test -f deps/dns/resolver.py
test -e /usr/bin/certbot
test -d /etc/letsencrypt/accounts/acme-v02.api.letsencrypt.org/directory
test -d /opt/1panel/apps/openresty/openresty/root/.well-known/acme-challenge
test -d /etc/letsencrypt/renewal-hooks/deploy
test -z "$(python3 -c 'import sqlite3;print(sqlite3.connect("file:/opt/myagent-ops/state/plans.sqlite3?mode=ro",uri=True).execute("select count(*) from plans where status=? or (status=? and expires>unixepoch())",("running","pending")).fetchone()[0] or "")')"
backup=$(mktemp -d ./before-dns-XXXXXXXX)
cp -p "$base/host_ops.py" "$backup/"
cp -p /etc/systemd/system/myagent-ops.service "$backup/"
test ! -e "$base/dns-deps"
test ! -e /usr/local/sbin/myagent-dnspod
test ! -e /etc/letsencrypt/renewal-hooks/deploy/70-myagent
install -d -m 700 /opt/1panel/www/myagent-tls
cp -a deps "$base/dns-deps"
install -m 600 dns_provider.py dns_site.py host_ops.py host_script.py repair_host.py repair_la.py project_scope.py live_ops.py "$base/"
install -m 700 dns_admin.py /usr/local/sbin/myagent-dnspod
printf '%s\n' '#!/bin/sh' 'exec /usr/bin/python3 -IB /opt/myagent-ops/dns_site.py' > /etc/letsencrypt/renewal-hooks/deploy/70-myagent
chmod 700 /etc/letsencrypt/renewal-hooks/deploy/70-myagent
install -m 644 host-ops.service /etc/systemd/system/myagent-ops.service
restore() {
  cp -p "$backup/host_ops.py" "$base/"
  cp -p "$backup/myagent-ops.service" /etc/systemd/system/
  systemctl daemon-reload
  systemctl restart myagent-ops
}
systemctl daemon-reload
if ! systemctl restart myagent-ops; then restore; exit 1; fi
sleep 2
if ! systemctl is-active --quiet myagent-ops || ! test -S "$base/run/control.sock"; then restore;exit 1;fi
RENEWED_LINEAGE=/etc/letsencrypt/live/not-managed /etc/letsencrypt/renewal-hooks/deploy/70-myagent
echo "DNS module installed. Backup $backup"
