#!/usr/bin/env bash
# MyDesk Agent for Linux. Only the installer needs root; the timer runs unprivileged.
set -euo pipefail
export LC_ALL=C PATH=/usr/sbin:/usr/bin:/sbin:/bin
umask 077
directory=/etc/mydesk-agent
account=mydesk-agent

read_counters() {
    local interface
    interface=$(awk 'NR>1 && $2=="00000000" && $8=="00000000" && $1!="lo" && (!found || $7+0<metric) {metric=$7+0; dev=$1; found=1} END{print dev}' /proc/net/route)
    if [[ -z $interface && -r /proc/net/ipv6_route ]]; then
        interface=$(awk '$1 ~ /^0+$/ && $2=="00" && $10!="lo" {print $10;exit}' /proc/net/ipv6_route)
    fi
    awk -v dev="$interface" '
        FILENAME=="/proc/stat" && $1=="cpu" {
            for (i=2;i<=9;i++) total+=$i
            idle=$5+$6
        }
        FILENAME=="/proc/uptime" {clock=$1}
        FILENAME=="/proc/net/dev" && $1==dev":" {rx=$2; tx=$10}
        END {
            if(!total || !clock) exit 1
            printf "%.0f %.0f %s %s %s %s\n",total,idle,clock,(dev?dev:"-"),(length(tx)?tx:"null"),(length(rx)?rx:"null")
        }' /proc/stat /proc/uptime /proc/net/dev
}

sample() {
    local first last mem disk load
    first=$(read_counters)
    sleep 1
    last=$(read_counters)
    mem=$(awk '/^MemTotal:/ {t=$2} /^MemAvailable:/ {a=$2; found=1}
        END{if(!t || !found || a>t) exit 1; printf "%.2f",100*(t-a)/t}' /proc/meminfo)
    disk=$(df -Pk / | awk 'NR==2 && $3+$4>0 {printf "%.2f",100*$3/($3+$4);found=1} END{if(!found)exit 1}')
    load=$(awk '{printf "[%.2f,%.2f,%.2f]",$1,$2,$3}' /proc/loadavg)
    awk -v first="$first" -v last="$last" -v mem="$mem" -v disk="$disk" -v load="$load" -v stamp="$(date +%s)" '
        function speed(i) {
            if (a[4]!=b[4] || a[i]=="null" || b[i]=="null" || b[i]+0<a[i]+0 || dt<=0) return "null"
            return sprintf("%.2f",(b[i]-a[i])/dt)
        }
        BEGIN {
            split(first,a," "); split(last,b," ")
            dt=b[3]-a[3]; total=b[1]-a[1]; idle=b[2]-a[2]
            if (total<=0 || idle<0 || idle>total) exit 1
            printf "{\"timestamp\":%s,\"metrics\":{\"status\":\"up\",\"cpu\":%.2f,",stamp,100*(1-idle/total)
            printf "\"ram\":%s,\"disk\":%s,\"uptime\":%d,\"load\":%s,",mem,disk,b[3],load
            printf "\"network\":{\"sent_bytes\":%s,\"received_bytes\":%s,",b[5],b[6]
            printf "\"sent_bytes_per_second\":%s,\"received_bytes_per_second\":%s}}}\n",speed(5),speed(6)
        }'
}

post() {
    local path=$1 payload=$2
    # Keep the device credential out of curl's process arguments and diagnostic output.
    printf 'header = "Authorization: Bearer %s"\n' "$credential" |
        curl -q -fsS --config - --proto '=https' --noproxy '*' --connect-timeout 8 --max-time 22 \
            --header 'Content-Type: application/json' --data-binary "$payload" "$origin$path"
}

report() {
    local origin credential payload receipt
    { read -r origin; read -r credential; } < "$directory/connection"
    [[ $credential =~ ^[A-Za-z0-9_-]{43}$ && $origin == https://* ]]
    payload=$(sample)
    receipt=$(post /api/agent/report "$payload")
    [[ $receipt == *'"received_at"'* ]]
}

install_agent() {
    local origin=${1%/} credential=${2:-} reply
    if ((EUID!=0)); then echo "请以 root 身份安装 MyDesk Agent" >&2; exit 1; fi
    if [[ $credential == - ]]; then read -r credential; fi
    [[ $origin =~ ^https://([a-zA-Z0-9.-]+|\[[a-fA-F0-9:]+\])(:[0-9]{1,5})?$ && $credential =~ ^[A-Za-z0-9_-]{43}$ ]] || { echo "安装参数无效" >&2; exit 1; }
    for tool in awk curl df sleep date systemctl install getent useradd; do command -v "$tool" >/dev/null; done
    [[ -d /run/systemd/system ]]
    sample >/dev/null
    if ! getent passwd "$account" >/dev/null; then
        useradd --system --user-group --no-create-home --home-dir /nonexistent --shell /sbin/nologin "$account"
    fi
    [[ $(id -u "$account") != 0 && $(id -gn "$account") == "$account" ]]
    install -d -m 0750 -o root -g "$account" "$directory"
    install -d -m 0755 -o root -g root /usr/local/libexec/mydesk-agent
    tmp=$(mktemp -d "$directory/.stage.XXXXXXXX")
    trap 'rm -f "$tmp/agent" "$tmp/service" "$tmp/timer" "$tmp/connection"; rmdir "$tmp"' EXIT
    curl -q -fsS --proto '=https' --noproxy '*' --connect-timeout 8 --max-time 25 \
        "$origin/api/agent/install.sh" -o "$tmp/agent"
    bash -n "$tmp/agent"
    grep -q '^# MyDesk Agent for Linux' "$tmp/agent"
    cat > "$tmp/service" <<'UNIT'
[Unit]
Description=MyDesk host metrics report
After=network-online.target

[Service]
Type=oneshot
User=mydesk-agent
Group=mydesk-agent
ExecStart=/bin/bash /usr/local/libexec/mydesk-agent/agent --report
TimeoutStartSec=40
NoNewPrivileges=true
PrivateTmp=true
ProtectHome=true
ProtectSystem=full
CapabilityBoundingSet=
UMask=0077
UNIT
    cat > "$tmp/timer" <<'UNIT'
[Unit]
Description=Send MyDesk metrics every minute

[Timer]
OnBootSec=30s
OnUnitActiveSec=60s
AccuracySec=1s
Unit=mydesk-agent.service

[Install]
WantedBy=timers.target
UNIT
    reply=$(post /api/agent/enroll '{}')
    credential=$(printf '%s' "$reply" | sed -nE 's/^.*"token"[[:space:]]*:[[:space:]]*"([A-Za-z0-9_-]{43})".*$/\1/p')
    [[ $credential =~ ^[A-Za-z0-9_-]{43}$ ]] || { echo "注册失败，请重新生成安装命令" >&2; exit 1; }
    printf '%s\n%s\n' "$origin" "$credential" > "$tmp/connection"
    chown root:"$account" "$tmp/connection"
    chmod 0640 "$tmp/connection"
    mv -f "$tmp/connection" "$directory/connection"
    install -m 0755 "$tmp/agent" /usr/local/libexec/mydesk-agent/agent
    install -m 0644 "$tmp/service" /etc/systemd/system/mydesk-agent.service
    install -m 0644 "$tmp/timer" /etc/systemd/system/mydesk-agent.timer
    if command -v restorecon >/dev/null; then restorecon -R "$directory" /usr/local/libexec/mydesk-agent; fi
    systemctl daemon-reload
    systemctl enable mydesk-agent.timer
    systemctl start mydesk-agent.service
    systemctl restart mydesk-agent.timer
    echo "MyDesk Agent 已安装，首次上报成功。"
}

case "${1:-}" in
    --sample) sample ;;
    --report) report ;;
    https://*) install_agent "$@" ;;
    *) echo "请使用 MyDesk 中生成的安装命令" >&2; exit 1 ;;
esac
