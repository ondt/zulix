# nix run .#test-server: a local, throwaway Zulip Server 13.5 with seeded content, for trying Zulix
# against and for generating its Baseline Profile. It runs Zulip's official container image and the
# services its compose file defines (PostgreSQL, memcached, RabbitMQ, Redis) in one rootless podman
# pod, and listens on https://127.0.0.1:8443, which an Android emulator reaches as
# https://10.0.2.2:8443. Nothing here talks to any other Zulip server.
#
# Usage: nix run .#test-server -- start [--keep] | stop | status | shell [command...] | logs [service]
#
#   start         Starts from freshly seeded content, with message dates spread over the 30 days up
#                 to now. The first start seeds it (a few minutes) and keeps a copy; later starts
#                 restore that copy in seconds.
#   start --keep  Keeps the data of the last run, for manual testing across restarts.
#   shell         A root shell (or the command) in the Zulip container.
#   logs          The log of a service: zulip (default), database, memcached, rabbitmq or redis.
#
# The certificate is app/src/testServer/res/raw/test_server_cert.pem, which only the builds that
# never ship trust. Its key, server.key here, is committed on purpose: it guards nothing but this
# local server.
#
# Needs rootless podman to work for the user: newuidmap and newgidmap, and ranges in /etc/subuid
# and /etc/subgid (NixOS gives every normal user one).
#
# Environment (the flake sets all but the last):
#   ZULIX_TEST_SERVER_CERT    TLS certificate
#   ZULIX_TEST_SERVER_KEY     its private key
#   ZULIX_TEST_SERVER_SEED    seed.py
#   ZULIX_TEST_SERVER_IMAGES  one "service image-reference image-archive" line per service
#   ZULIX_TEST_SERVER_STATE   podman storage, data, seeded copy (default: $XDG_STATE_HOME/zulix/test-server)
#
# Delete the state directory (podman unshare rm -rf, since the containers own files there) to start
# over from scratch.

cert=${ZULIX_TEST_SERVER_CERT:?ZULIX_TEST_SERVER_CERT is not set}
key=${ZULIX_TEST_SERVER_KEY:?ZULIX_TEST_SERVER_KEY is not set}
seed_py=${ZULIX_TEST_SERVER_SEED:?ZULIX_TEST_SERVER_SEED is not set}
images=${ZULIX_TEST_SERVER_IMAGES:?ZULIX_TEST_SERVER_IMAGES is not set}
state=${ZULIX_TEST_SERVER_STATE:-${XDG_STATE_HOME:-$HOME/.local/state}/zulix/test-server}

# The emulator sees the host's loopback as 10.0.2.2. The certificate and every URL the server
# hands out use this host and port.
https_port=8443
external_host=10.0.2.2:$https_port
server_url=https://$external_host

pod=zulix-test-server
services=(database memcached rabbitmq redis zulip)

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

data=$state/data
seeded=$state/seeded

log() { printf '[test-server] %s\n' "$*" >&2; }
die() {
    log "error: $*"
    exit 1
}

# A podman of its own: storage, config and runtime files all under the state directory, so it
# neither sees nor touches the user's other containers.
setup_podman() {
    local run=${XDG_RUNTIME_DIR:-/tmp}/zulix-test-server
    mkdir -p "$state/containers" "$run"
    cat >"$state/containers/storage.conf" <<EOF
[storage]
driver = "overlay"
graphroot = "$state/storage"
runroot = "$run/storage"
EOF
    cat >"$state/containers/containers.conf" <<EOF
[engine]
tmp_dir = "$run/libpod"
events_logger = "file"
EOF
    echo '{"default":[{"type":"reject"}],"transports":{"docker-archive":{"":[{"type":"insecureAcceptAnything"}]}}}' \
        >"$state/containers/policy.json"
}
pm() { XDG_CONFIG_HOME=$state podman "$@"; }

running() {
    [[ $(pm pod inspect --format '{{.State}}' "$pod" 2>/dev/null) == Running ]]
}

https_get() {
    curl -fsS --max-time 10 --cacert "$cert" --resolve "$external_host:127.0.0.1" "$server_url$1"
}

# Loads each pinned image archive from the Nix store once, and drops images no longer pinned.
declare -A image_ref
load_images() {
    mkdir -p "$state/images"
    local service ref archive changed=""
    while read -r service ref archive; do
        [[ -n $service ]] || continue
        # Docker Hub names in full, as podman stores them.
        if [[ $ref != */* ]]; then
            ref=docker.io/library/$ref
        elif [[ ${ref%%/*} != *.* ]]; then
            ref=docker.io/$ref
        fi
        image_ref[$service]=$ref
        if [[ $(cat "$state/images/$service" 2>/dev/null) != "$archive" ]] || ! pm image exists "$ref"; then
            log "loading the $service image"
            pm load -q -i "$archive" >/dev/null || die "loading $archive failed"
            echo "$archive" >"$state/images/$service"
            changed=1
        fi
    done <<<"$images"
    if [[ -n $changed ]]; then
        local wanted=" ${image_ref[*]} " image
        for image in $(pm images --format '{{.Repository}}:{{.Tag}}'); do
            [[ $wanted == *" $image "* ]] || pm rmi -f "$image" >/dev/null 2>&1 || true
        done
        pm image prune -f >/dev/null 2>&1 || true
    fi
}

# The commands in single quotes run in the containers.
# shellcheck disable=SC2016
run_services() {
    log "starting the containers"
    pm pod rm -f -t 10 "$pod" >/dev/null 2>&1 || true
    pm pod create --name "$pod" --hostname "$pod" -p "127.0.0.1:$https_port:443" >/dev/null
    local sec=(-v "$data/secrets:/run/secrets:ro")
    pm run -d --pull=never --pod "$pod" --name "$pod-database" "${sec[@]}" \
        -e POSTGRES_DB=zulip -e POSTGRES_USER=zulip -e POSTGRES_PASSWORD_FILE=/run/secrets/zulip__postgres_password \
        -v "$data/postgresql:/var/lib/postgresql/data" "${image_ref[database]}" >/dev/null
    # The memcached, RabbitMQ and Redis commands are the ones from docker-zulip's compose.yaml.
    pm run -d --pull=never --pod "$pod" --name "$pod-memcached" "${sec[@]}" \
        -e SASL_CONF_PATH=/home/memcache/memcached.conf -e MEMCACHED_SASL_PWDB=/home/memcache/memcached-sasl-db \
        -e MEMCACHED_PASSWORD_FILE=/run/secrets/zulip__memcached_password \
        "${image_ref[memcached]}" sh -euc '
echo "mech_list: plain" > "$SASL_CONF_PATH"
echo "zulip@$HOSTNAME:$(cat $MEMCACHED_PASSWORD_FILE)" > "$MEMCACHED_SASL_PWDB"
echo "zulip@localhost:$(cat $MEMCACHED_PASSWORD_FILE)" >> "$MEMCACHED_SASL_PWDB"
exec memcached -S' >/dev/null
    pm run -d --pull=never --pod "$pod" --name "$pod-rabbitmq" "${sec[@]}" \
        -e RABBITMQ_DEFAULT_USER=zulip -e RABBITMQ_PASSWORD_FILE=/run/secrets/zulip__rabbitmq_password \
        "${image_ref[rabbitmq]}" sh -euc '
export RABBITMQ_DEFAULT_PASS="$(cat $RABBITMQ_PASSWORD_FILE)"
echo "default_user = \$(RABBITMQ_DEFAULT_USER)" >> /etc/rabbitmq/rabbitmq.conf
echo "default_pass = \$(RABBITMQ_DEFAULT_PASS)" >> /etc/rabbitmq/rabbitmq.conf
exec docker-entrypoint.sh rabbitmq-server' >/dev/null
    pm run -d --pull=never --pod "$pod" --name "$pod-redis" "${sec[@]}" -e REDIS_PASSWORD_FILE=/run/secrets/zulip__redis_password \
        "${image_ref[redis]}" sh -euc '/usr/local/bin/docker-entrypoint.sh --requirepass "$(cat $REDIS_PASSWORD_FILE)"' >/dev/null
    wait_database
    if [[ -n ${redate:-} ]]; then
        redate_messages
    fi
    # All services share the pod's loopback, which is where the image looks for them by default.
    pm run -d --pull=never --pod "$pod" --name "$pod-zulip" "${sec[@]}" -v "$data/zulip:/data" \
        -e SETTING_EXTERNAL_HOST="$external_host" \
        -e SETTING_ZULIP_ADMINISTRATOR=admin@zulix.test \
        -e CERTIFICATES=manual \
        -e AUTO_BACKUP_ENABLED=False \
        -e SETTING_FAKE_EMAIL_DOMAIN=zulix.test \
        -e SETTING_RATE_LIMITING=False \
        -e SETTING_RATE_LIMITING_AUTHENTICATE=False \
        -e SETTING_INLINE_URL_EMBED_PREVIEW=False \
        -e SETTING_ENABLE_GRAVATAR=False \
        "${image_ref[zulip]}" >/dev/null
}

wait_database() {
    local deadline=$((SECONDS + 120))
    until pm exec "$pod-database" pg_isready -q -U zulip -d zulip 2>/dev/null; do
        ((SECONDS < deadline)) || die "PostgreSQL didn't start, see: nix run .#test-server -- logs database"
        sleep 1
    done
}

wait_ready() {
    local deadline=$((SECONDS + 900))
    until https_get /api/v1/server_settings 2>/dev/null | grep -q '"zulip_version"'; do
        [[ $(pm inspect --format '{{.State.Running}}' "$pod-zulip" 2>/dev/null) == true ]] ||
            die "the Zulip container exited, see: nix run .#test-server -- logs"
        ((SECONDS < deadline)) || die "the server didn't answer on $server_url"
        sleep 2
    done
}

# Spreads the messages over the 30 days up to now, keeping their order, so a copy seeded weeks
# ago still looks recent.
redate_messages() {
    pm exec -i "$pod-database" psql -q -v ON_ERROR_STOP=1 -U zulip -d zulip >/dev/null <<'SQL' ||
WITH m AS (
    SELECT id, row_number() OVER (ORDER BY id) AS n, count(*) OVER () AS total FROM zerver_message
)
UPDATE zerver_message SET date_sent = now() - interval '10 minutes'
    - interval '30 days' * ((m.total - m.n)::float8 / greatest(m.total - 1, 1))
FROM m WHERE zerver_message.id = m.id;
SQL
        die "redating the messages failed"
}

wipe() { # dir...
    pm unshare rm -rf "$@"
}

new_data() {
    wipe "$data"
    mkdir -p "$data/secrets" "$data/postgresql" "$data/zulip/certs/manual"
    local name
    for name in postgres_password memcached_password rabbitmq_password redis_password secret_key; do
        python3 -c 'import secrets; print(secrets.token_hex(24), end="")' >"$data/secrets/zulip__$name"
    done
    python3 -c 'import secrets; print(secrets.token_urlsafe(12))' >"$data/password"
}

install_cert() {
    install -m 644 "$cert" "$data/zulip/certs/manual/zulip.combined-chain.crt"
    install -m 600 "$key" "$data/zulip/certs/manual/zulip.key"
}

manage() { pm exec -i --user zulip "$pod-zulip" /home/zulip/deployments/current/manage.py "$@"; }

seed() {
    log "seeding a new server (a few minutes, once)"
    new_data
    install_cert
    run_services
    wait_ready
    log "creating the organization and users"
    local owner=${other_users[0]} entry
    manage create_realm "Zulix Test" "${owner%%|*}" "${owner#*|}" --password-file /dev/stdin <"$data/password" >/dev/null ||
        die "creating the organization failed"
    for entry in "$test_email|$test_name" "${other_users[@]:1}"; do
        manage create_user -r '' "${entry%%|*}" "${entry#*|}" --password-file /dev/stdin <"$data/password" >/dev/null ||
            die "creating ${entry%%|*} failed"
    done
    local others=()
    for entry in "${other_users[@]}"; do
        others+=("${entry%%|*}")
    done
    log "seeding messages"
    python3 -I "$seed_py" --url "https://127.0.0.1:$https_port" --host "$external_host" --cacert "$cert" \
        --password-file "$data/password" --test-email "$test_email" --others "$(
            IFS=,
            echo "${others[*]}"
        )" >&2 || die "seeding failed"
    log "keeping a copy of the seeded server"
    pm pod stop -t 60 "$pod" >/dev/null
    pm pod rm -f "$pod" >/dev/null
    wipe "$seeded.tmp"
    pm unshare cp -a "$data" "$seeded.tmp"
    echo "$seed_key" >"$seeded.tmp/key"
    wipe "$seeded"
    mv "$seeded.tmp" "$seeded"
}

print_login() {
    local entry
    {
        echo "Zulix test server, Zulip 13.5, organization \"Zulix Test\""
        echo "  emulator:  $server_url"
        echo "  this host: https://127.0.0.1:$https_port"
        echo "  users (all with the password below): $test_email ($test_name, the main one)"
        for entry in "${other_users[@]}"; do
            echo "    ${entry%%|*} (${entry#*|})"
        done
        echo "  Only the nonMinifiedRelease and benchmarkRelease builds trust its certificate."
    } >&2
    printf 'url=%s\nemail=%s\npassword=%s\n' "$server_url" "$test_email" "$(<"$data/password")"
}

start() {
    local keep=""
    case ${1:-} in
    "") ;;
    --keep) keep=1 ;;
    *) die "unknown option $1; usage: start [--keep]" ;;
    esac
    local t0=$SECONDS
    [[ -r $cert && -r $key ]] || die "certificate or key missing: $cert $key"
    mkdir -p "$state"
    setup_podman
    load_images
    if [[ -n $keep && -f $data/password && -d $data/postgresql ]]; then
        if running; then
            log "already running"
        else
            run_services
        fi
    else
        # A new seed whenever seed.py or an image changes.
        seed_key=$(sha256sum <<<"$seed_py $images" | cut -d' ' -f1)
        if [[ $(cat "$seeded/key" 2>/dev/null) != "$seed_key" ]]; then
            pm pod rm -f -t 10 "$pod" >/dev/null 2>&1 || true
            seed
        fi
        log "restoring the seeded content"
        pm pod rm -f -t 10 "$pod" >/dev/null 2>&1 || true
        wipe "$data"
        pm unshare cp -a "$seeded" "$data"
        rm -f "$data/key"
        install_cert
        redate=1 run_services
    fi
    log "waiting for Zulip to answer"
    wait_ready
    log "ready after $((SECONDS - t0))s"
    print_login
}

stop() {
    setup_podman
    if ! pm pod exists "$pod" 2>/dev/null; then
        log "not running"
        return
    fi
    pm pod stop -t 60 "$pod" >/dev/null
    pm pod rm -f "$pod" >/dev/null
    log "stopped; the data stays for start --keep"
}

case ${1:-} in
start)
    shift
    start "$@"
    ;;
stop) stop ;;
status)
    setup_podman
    if running; then
        echo running
    else
        echo stopped
    fi
    ;;
shell)
    shift
    setup_podman
    running || die "not running"
    if (($#)); then
        pm exec -it "$pod-zulip" "$@"
    else
        pm exec -it "$pod-zulip" bash
    fi
    ;;
logs)
    shift
    setup_podman
    service=${1:-zulip}
    [[ " ${services[*]} " == *" $service "* ]] || die "no service $service; one of: ${services[*]}"
    pm logs "$pod-$service"
    ;;
*)
    echo "usage: nix run .#test-server -- start [--keep] | stop | status | shell [command...] | logs [service]" >&2
    exit 2
    ;;
esac
