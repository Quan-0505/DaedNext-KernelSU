#!/system/bin/sh
# Read-only routing observations. Never read WireGuard configuration or keys.
MODDIR=${MODDIR:-${0%/scripts/*}}
. "$MODDIR/scripts/root-env.sh" || exit 1
case "${1:-}" in ''|*[!0-9]*) exit 2 ;; esac
[ "$1" -ge 10000 ] && [ "$1" -le 2147483647 ] || exit 2
printf '[links]\n'
/system/bin/ip -d -o link show 2>/dev/null || exit 3
printf '[routes4]\n'
/system/bin/ip -4 route show table all 2>/dev/null
printf '[routes6]\n'
/system/bin/ip -6 route show table all 2>/dev/null
printf '[rules4]\n'
/system/bin/ip -4 rule show 2>/dev/null
printf '[rules6]\n'
/system/bin/ip -6 rule show 2>/dev/null
printf '[app4]\n'
/system/bin/ip -4 route get 1.1.1.1 uid "$1" 2>/dev/null
printf '[app6]\n'
/system/bin/ip -6 route get 2606:4700:4700::1111 uid "$1" 2>/dev/null
printf '[privateDns]\n'
/system/bin/settings get global private_dns_mode 2>/dev/null
printf '[end]\n'
