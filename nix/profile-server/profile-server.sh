# nix run .#profile-server: a throwaway, local Zulip Server 13.5 for generating Zulix's
# Baseline Profile. It runs in a Debian 13 VM (qemu + KVM, user-mode network)
# and listens on https://127.0.0.1:8443, which an Android emulator reaches as
# https://10.0.2.2:8443. Nothing here talks to any other Zulip server.
#
# Usage: nix run .#profile-server -- start|stop|status|ssh [command...]
#
# The certificate is app/src/profileServer/res/raw/profile_server_cert.pem, which only the
# builds that never ship trust. Its key, server.key here, is committed on purpose: it guards
# nothing but this local server.
#
# Environment (the flake sets the first three):
#   ZULIX_PROFILE_SERVER_CERT   TLS certificate
#   ZULIX_PROFILE_SERVER_KEY    its private key
#   ZULIX_PROFILE_SERVER_SEED   seed.py
#   ZULIX_PROFILE_SERVER_STATE  VM disk, keys, logs (default: $XDG_STATE_HOME/zulix/profile-server)
#   ZULIX_PROFILE_SERVER_SSH_PORT  host port forwarded to the VM's ssh (default: 8022)
#
# Delete the state directory to start over from scratch.

cert=${ZULIX_PROFILE_SERVER_CERT:?ZULIX_PROFILE_SERVER_CERT is not set}
key=${ZULIX_PROFILE_SERVER_KEY:?ZULIX_PROFILE_SERVER_KEY is not set}
seed_py=${ZULIX_PROFILE_SERVER_SEED:?ZULIX_PROFILE_SERVER_SEED is not set}
state=${ZULIX_PROFILE_SERVER_STATE:-${XDG_STATE_HOME:-$HOME/.local/state}/zulix/profile-server}
ssh_port=${ZULIX_PROFILE_SERVER_SSH_PORT:-8022}

# The emulator sees the host's loopback as 10.0.2.2. The certificate and every
# URL the server hands out use this host and port.
https_port=8443
external_host=10.0.2.2:$https_port
server_url=https://$external_host

image_name=debian-13-genericcloud-amd64-20261217-2695.qcow2
image_url=https://cloud.debian.org/images/cloud/trixie/20261217-2695/$image_name
image_sha512=95353a3ba8480eb3560ccbb6cff82738d9d0fb066cc30fff9ce8d6978468f8cb82d5b935b8f150d3f481f33dba62be6b2236e7a79111e33569762269867a2e42
zulip_name=zulip-server-13.5.tar.gz
zulip_url=https://download.zulip.com/server/$zulip_name
zulip_sha256=283df94f24f20c257fa5be34b830dbd03f6f93e4a331920f24a775671769f4d4

vm_cpus=4
vm_memory=6144
vm_disk_size=32G

test_email=profile@zulix.test
test_name="Pat Profile"
# Other users, as "email|full name". The first one creates the realm and owns it.
other_users=(
    "alice@zulix.test|Alice Nováková"
    "bob@zulix.test|Bob Dvořák"
    "carol@zulix.test|Carol Svoboda"
    "dave@zulix.test|Dave Kim"
    "eve@zulix.test|Eve Laine"
)

pidfile=$state/qemu.pid
monitor=$state/monitor.sock

log() { printf '[profile-server] %s\n' "$*" >&2; }
die() {
    log "error: $*"
    exit 1
}

common_ssh_opts=(
    -i "$state/ssh_key"
    -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o LogLevel=ERROR
    -o ConnectTimeout=5 -o BatchMode=yes -o ServerAliveInterval=15
)
vm_ssh() { ssh "${common_ssh_opts[@]}" -p "$ssh_port" zulix@127.0.0.1 "$@"; }
vm_scp() { scp -q "${common_ssh_opts[@]}" -P "$ssh_port" "$@"; }
# Runs the script on stdin as root in the VM, with the given arguments.
vm_root_script() { vm_ssh "sudo bash -s --$(printf ' %q' "$@")"; }

running() {
    [[ -f $pidfile ]] && kill -0 "$(<"$pidfile")" 2>/dev/null
}

https_get() {
    curl -fsS --max-time 10 --cacert "$cert" --resolve "$external_host:127.0.0.1" "$server_url$1"
}

download() { # url sha-command sum dest
    local url=$1 sumcmd=$2 sum=$3 dest=$4
    if [[ -f $dest ]]; then
        return
    fi
    log "downloading $url"
    local tries=0
    until curl -fSL --retry 10 --retry-all-errors -C - -o "$dest.part" "$url"; do
        tries=$((tries + 1))
        ((tries < 20)) || die "download of $url failed"
        sleep 3
    done
    if [[ $("$sumcmd" "$dest.part" | cut -d' ' -f1) != "$sum" ]]; then
        rm -f "$dest.part"
        die "checksum mismatch for $url"
    fi
    mv "$dest.part" "$dest"
}

prepare() {
    mkdir -p "$state"
    [[ -r $cert && -r $key ]] || die "certificate or key missing: $cert $key"
    download "$image_url" sha512sum "$image_sha512" "$state/$image_name"
    download "$zulip_url" sha256sum "$zulip_sha256" "$state/$zulip_name"
    if [[ ! -f $state/ssh_key ]]; then
        ssh-keygen -q -t ed25519 -N '' -C zulix-profile-server -f "$state/ssh_key"
    fi
    if [[ ! -f $state/password ]]; then
        (umask 077 && python3 -c 'import secrets; print(secrets.token_urlsafe(12))' >"$state/password")
    fi
    if [[ ! -f $state/disk.qcow2 ]]; then
        log "creating the VM disk"
        qemu-img create -q -f qcow2 -F qcow2 -b "$image_name" "$state/disk.qcow2" "$vm_disk_size"
    fi
    cat >"$state/user-data" <<EOF
#cloud-config
hostname: zulix-profile
users:
  - name: zulix
    sudo: ALL=(ALL) NOPASSWD:ALL
    shell: /bin/bash
    lock_passwd: true
    ssh_authorized_keys:
      - $(<"$state/ssh_key.pub")
ssh_pwauth: false
EOF
    printf 'instance-id: zulix-profile-server\nlocal-hostname: zulix-profile\n' >"$state/meta-data"
    cloud-localds "$state/seed.iso" "$state/user-data" "$state/meta-data"
}

boot() {
    log "booting the VM ($vm_cpus CPUs, $vm_memory MB, https on 127.0.0.1:$https_port, ssh on 127.0.0.1:$ssh_port)"
    rm -f "$pidfile" "$monitor"
    qemu-system-x86_64 \
        -name zulix-profile-server \
        -machine q35,accel=kvm -cpu host -smp "$vm_cpus" -m "$vm_memory" \
        -drive "file=$state/disk.qcow2,if=virtio,format=qcow2,discard=unmap" \
        -drive "file=$state/seed.iso,if=virtio,format=raw,readonly=on" \
        -nic "user,model=virtio-net-pci,hostfwd=tcp:127.0.0.1:$https_port-:443,hostfwd=tcp:127.0.0.1:$ssh_port-:22" \
        -object rng-random,filename=/dev/urandom,id=rng0 -device virtio-rng-pci,rng=rng0 \
        -display none -serial "file:$state/console.log" \
        -monitor "unix:$monitor,server=on,wait=off" \
        -pidfile "$pidfile" -daemonize
    local deadline=$((SECONDS + 300))
    until vm_ssh true 2>/dev/null; do
        running || die "the VM exited, see $state/console.log"
        ((SECONDS < deadline)) || die "no ssh after 5 minutes, see $state/console.log"
        sleep 2
    done
    log "VM is up after ${SECONDS}s"
}

install_zulip() {
    log "installing Zulip 13.5 in the VM (10 to 30 minutes), log: $state/install.log"
    vm_scp "$state/$zulip_name" "$cert" "$key" "$state/password" zulix@127.0.0.1:/tmp/
    vm_root_script "$external_host" "$(basename "$cert")" "$(basename "$key")" >>"$state/install.log" 2>&1 <<'EOF' ||
set -euxo pipefail
external_host=$1
export DEBIAN_FRONTEND=noninteractive
cloud-init status --wait >/dev/null || true
install -d -m 755 /etc/ssl/certs /etc/ssl/private
install -m 644 "/tmp/$2" /etc/ssl/certs/zulip.combined-chain.crt
install -m 600 "/tmp/$3" /etc/ssl/private/zulip.key
rm -rf /root/zulip-server-13.5
tar -xzf /tmp/zulip-server-13.5.tar.gz -C /root
/root/zulip-server-13.5/scripts/setup/install --hostname="$external_host" --email=admin@zulix.test --no-push-notifications
cat >>/etc/zulip/settings.py <<'SETTINGS'

## Zulix profile server: throwaway and offline.
# Bots and hidden emails need a real-looking domain; 10.0.2.2 isn't one.
FAKE_EMAIL_DOMAIN = "zulix.test"
RATE_LIMITING = False
RATE_LIMITING_AUTHENTICATE = False
INLINE_URL_EMBED_PREVIEW = False
ENABLE_GRAVATAR = False
SETTINGS
su zulip -c /home/zulip/deployments/current/scripts/restart-server
EOF
        die "Zulip install failed; see $state/install.log and /var/log/zulip/install.log in the VM (nix run .#profile-server -- ssh)"
    touch "$state/installed"
}

create_users() {
    log "creating the organization and users"
    local args=() entry
    for entry in "${other_users[@]}"; do
        args+=("${entry%%|*}" "${entry#*|}")
    done
    vm_root_script "$test_email" "$test_name" "${args[@]}" >>"$state/install.log" 2>&1 <<'EOF' ||
set -euxo pipefail
manage() { sudo -u zulip /home/zulip/deployments/current/manage.py "$@"; }
install -m 644 /tmp/password /tmp/zulix-password
test_email=$1 test_name=$2
shift 2
owner_email=$1 owner_name=$2
shift 2
manage create_realm "Zulix Profile" "$owner_email" "$owner_name" --password-file /tmp/zulix-password
manage create_user -r '' "$test_email" "$test_name" --password-file /tmp/zulix-password
while (($#)); do
    manage create_user -r '' "$1" "$2" --password-file /tmp/zulix-password
    shift 2
done
rm -f /tmp/zulix-password /tmp/password
EOF
        die "creating users failed, see $state/install.log"
}

seed() {
    log "seeding messages (a few minutes)"
    local others=() entry
    for entry in "${other_users[@]}"; do
        others+=("${entry%%|*}")
    done
    python3 -I "$seed_py" --url "https://127.0.0.1:$https_port" --host "$external_host" --cacert "$cert" \
        --password-file "$state/password" --test-email "$test_email" --others "$(
            IFS=,
            echo "${others[*]}"
        )" || die "seeding failed"
    log "spreading message dates over the last 30 days"
    vm_root_script >>"$state/install.log" 2>&1 <<'EOF' ||
set -euxo pipefail
sudo -u zulip /home/zulip/deployments/current/manage.py shell <<'PY'
from datetime import timedelta
from django.utils.timezone import now
from zerver.models import Message
ids = list(Message.objects.order_by("id").values_list("id", flat=True))
end = now() - timedelta(minutes=10)
step = timedelta(days=30) / max(1, len(ids))
for i, mid in enumerate(ids):
    Message.objects.filter(id=mid).update(date_sent=end - step * (len(ids) - 1 - i))
print(f"redated {len(ids)} messages")
PY
/home/zulip/deployments/current/scripts/setup/flush-memcached
su zulip -c /home/zulip/deployments/current/scripts/restart-server
EOF
        die "redating messages failed, see $state/install.log"
    touch "$state/seeded"
}

wait_ready() {
    local deadline=$((SECONDS + 600))
    until https_get /api/v1/server_settings 2>/dev/null | grep -q '"zulip_version"'; do
        running || die "the VM exited, see $state/console.log"
        ((SECONDS < deadline)) || die "the server didn't answer on $server_url"
        sleep 2
    done
}

start() {
    local t0=$SECONDS
    prepare
    if running; then
        log "the VM is already running"
    else
        boot
    fi
    [[ -f $state/installed ]] || install_zulip
    log "waiting for Zulip to answer"
    wait_ready
    if [[ ! -f $state/users ]]; then
        create_users
        touch "$state/users"
    fi
    if [[ ! -f $state/seeded ]]; then
        seed
        wait_ready
    fi
    log "ready after $((SECONDS - t0))s"
    printf 'url=%s\nemail=%s\npassword=%s\n' "$server_url" "$test_email" "$(<"$state/password")"
}

stop() {
    if ! running; then
        log "the VM isn't running"
        rm -f "$pidfile"
        return
    fi
    local pid
    pid=$(<"$pidfile")
    log "shutting the VM down"
    vm_ssh sudo systemctl poweroff 2>/dev/null || true
    local deadline=$((SECONDS + 90))
    while kill -0 "$pid" 2>/dev/null; do
        if ((SECONDS >= deadline)); then
            log "no clean shutdown after 90s, asking ACPI"
            python3 -c 'import socket, sys
s = socket.socket(socket.AF_UNIX)
s.connect(sys.argv[1])
s.sendall(b"system_powerdown\n")' "$monitor" || true
            sleep 30
            kill "$pid" 2>/dev/null || true
            break
        fi
        sleep 1
    done
    rm -f "$pidfile"
    log "stopped"
}

case ${1:-} in
start) start ;;
stop) stop ;;
status)
    if running; then
        echo running
    else
        echo stopped
    fi
    ;;
ssh)
    shift
    running || die "the VM isn't running"
    ssh "${common_ssh_opts[@]}" -p "$ssh_port" -t zulix@127.0.0.1 "$@"
    ;;
*)
    echo "usage: nix run .#profile-server -- start|stop|status|ssh [command...]" >&2
    exit 2
    ;;
esac
