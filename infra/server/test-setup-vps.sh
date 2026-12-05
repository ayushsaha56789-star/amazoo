#!/usr/bin/env bash
# Tests setup-vps.sh on a server made for the test only: Ubuntu 24.04 with systemd, in a container of its own, that
# stands for a newly rented server. The script runs on it twice, and the test checks what it did: the user and the
# keys, SSH, the firewall, fail2ban, the security updates, Docker, the time, the shop's code and its settings. The
# container is thrown away at the end. See docs/new-server.md.
#
#   ./test-setup-vps.sh
#
# It needs docker, about 10 minutes and the internet: some 300 MB of packages. Docker must allow privileged
# containers, as Docker Desktop and Docker on Linux do. Without bash, in a container, from the top folder of the
# repository:
#
#   docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v "$PWD:/repo:ro" docker:cli \
#     sh -c 'apk add -q bash && bash /repo/infra/server/test-setup-vps.sh'
set -Eeuo pipefail
# Git Bash on Windows: the paths are inside the test server, not on the computer
export LC_ALL=C MSYS_NO_PATHCONV=1
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
system=${TEST_SYSTEM:-ubuntu:24.04}
image=amazoo-setup-vps-test
name=amazoo-setup-vps-test-$(date +%s)-$$
env_file=/srv/amazoo/infra/server/.env
passed=0
status=0

command -v docker >/dev/null || { echo "docker is missing." >&2; exit 1; }
t=$(mktemp -d)

cleanup() {
  local result=$?
  docker exec "$name" swapoff /swapfile >/dev/null 2>&1 || true
  docker rm -f -v "$name" >/dev/null 2>&1 || true
  rm -rf "$t"
  if ((result == 0)); then
    echo "All $passed checks passed."
  else
    echo "The test failed after $passed checks that passed." >&2
  fi
}
trap cleanup EXIT
trap 'exit 130' INT TERM

# check WHAT COMMAND...: the test goes on only when COMMAND succeeds.
check() {
  local what=$1
  shift
  if "$@"; then
    passed=$((passed + 1))
    printf '  ok    %s\n' "$what"
  else
    printf '  FAIL  %s\n' "$what" >&2
    exit 1
  fi
}
# on COMMAND...: runs COMMAND on the test server.
on() { docker exec "$name" "$@"; }
# shellcheck disable=SC2329 # these are called through check
{
  not() { ! "$@"; }
  said() { grep -qF -- "$1" "$t/out"; }
  refused() { ((status == 1)) && said "$1"; }
  ran_to_end() { ((status == 0)) && said 'Next:'; }
  is() { [[ $1 == "$2" ]]; }
  matches() { [[ $1 =~ $2 ]]; }
}

# setup ARGUMENTS...: runs setup-vps.sh on the test server. What it says is shown, and kept in $t/out for said; how it
# ended is in status.
setup() {
  printf '    $ sudo bash setup-vps.sh %s\n' "$*"
  {
    local result=0
    docker exec "$name" bash /root/setup-vps.sh "$@" 2>&1 || result=$?
    echo "$result" >"$t/status"
  } | tee "$t/out" | while IFS= read -r line; do printf '    | %s\n' "$line"; done
  status=$(<"$t/status")
}

# ssh_in USER KEY [OPTIONS...]: signs in to the test server's SSH from the test server itself, and runs sudo -n true.
ssh_in() {
  local user=$1 key=$2
  shift 2
  on ssh -o BatchMode=yes -o StrictHostKeyChecking=no -o UserKnownHostsFile=/dev/null -o ConnectTimeout=10 \
    -o LogLevel=ERROR -i "$key" "$@" "$user@127.0.0.1" sudo -n true
}

echo "The test server: $system, with systemd"
docker build -q -t "$image" - >/dev/null <<EOF
FROM $system
LABEL amazoo.test=setup-vps
ENV container=docker
# what a newly rented server has from the start: systemd, SSH and sudo
RUN apt-get update && apt-get install -y --no-install-recommends systemd systemd-sysv systemd-timesyncd dbus \\
    openssh-server sudo ca-certificates && rm -rf /var/lib/apt/lists/*
STOPSIGNAL SIGRTMIN+3
CMD ["/sbin/init"]
EOF
# privileged, for systemd, the firewall and Docker inside it; Docker keeps its data in a volume of its own
docker run -d --name "$name" --label amazoo.test=setup-vps --hostname amazoo-test --privileged \
  --tmpfs /run --tmpfs /run/lock -v /var/lib/docker "$image" >/dev/null
# in its first moments systemd does not answer yet ("offline", or nothing): then it is asked again
state=''
for _ in $(seq 30); do
  state=$(on timeout 120 systemctl is-system-running --wait 2>/dev/null || true)
  [[ $state == '' || $state == offline ]] || break
  sleep 2
done
check "the test server started ($state)" matches "$state" '^(running|degraded)$'
docker exec -i "$name" sh -c 'cat >/root/setup-vps.sh' <"$here/setup-vps.sh"
on ssh-keygen -q -t ed25519 -N '' -C 'person@example.com' -f /root/person
on ssh-keygen -q -t ed25519 -N '' -C 'provider' -f /root/provider
on touch /root/before

echo "Before it changes anything"
setup --help
check "--help shows how to use it" said '--user NAME'
setup --user root
check "it does not take root as the user" refused 'cannot be used'
setup --swap 3T
check "it does not take a swap of 3T" refused 'The swap is a size'
setup --what
check "it does not take what it does not know" refused 'Not known: --what'
setup --key /root/nothing
check "it stops at a key file that is not there" refused 'there is no such file'
setup
check "it stops when there is no key at all, and says how to make one" refused 'ssh-keygen -t ed25519'
setup --check
check "--check finds things to look at" refused 'to look at.'
check "none of that changed anything" is "$(on find /etc /home /srv -newer /root/before -print -quit)" ''

echo "The first run, with a key, and the provider's key for root"
# such as AWS puts it: with options in front, that only say to sign in as another user
on sh -c 'install -d -m 700 /root/.ssh && printf "%s %s\n" "no-port-forwarding,command=\"echo Sign in as ubuntu; exit 142\"" \
  "$(cat /root/provider.pub)" >/root/.ssh/authorized_keys'
SECONDS=0
setup --user amazoo --key /root/person.pub --swap 64M
check "it ran to the end, in $((SECONDS / 60)) min $((SECONDS % 60)) s" ran_to_end
check "the user amazoo is in the group sudo" matches " $(on id -nG amazoo) " ' sudo '
check "amazoo has no password" matches "$(on getent shadow amazoo)" '^amazoo:\*:'
check "amazoo has both keys, without the provider's options" is "$(on cat /home/amazoo/.ssh/authorized_keys)" \
  "$(on cat /root/person.pub)"$'\n'"$(on cat /root/provider.pub)"
check "only amazoo can read their keys" is "$(on stat -c '%a %U' /home/amazoo/.ssh /home/amazoo/.ssh/authorized_keys)" \
  $'700 amazoo\n600 amazoo'
check "amazoo signs in with the key, and sudo asks for no password" ssh_in amazoo /root/person
check "amazoo signs in with the provider's key too" ssh_in amazoo /root/provider
# root's key has the provider's options, which would end a sign-in too: so it must be refused before them
out=$(ssh_in root /root/provider 2>&1 || true)
check "root cannot sign in, not even with its key" matches "$out" 'Permission denied'
out=$(ssh_in amazoo /root/person -o PubkeyAuthentication=no 2>&1 || true)
check "SSH offers no password" matches "$out" 'Permission denied \(publickey\)'
ufw=$(on ufw status)
while IFS= read -r line; do printf '    | %s\n' "$line"; done <<<"$ufw"
check "the firewall is on" matches "$ufw" 'Status: active'
if said 'cannot limit new SSH connections'; then
  # as on Docker Desktop, whose system cannot count connections: then SSH is simply let in, and the script says so
  check "SSH is open, for IPv4 and IPv6 (this computer cannot limit new connections, and the script said so)" \
    matches "$ufw" '22/tcp \(v6\) +ALLOW'
else
  check "SSH is limited, for IPv4 and IPv6" matches "$ufw" '22/tcp \(v6\) +LIMIT'
fi
# signing in from the test server itself goes round the firewall: so SSH is also tried from another computer
ip=$(docker inspect -f '{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}' "$name")
check "SSH answers from another computer, through the firewall" \
  docker run --rm --label amazoo.test=setup-vps "$image" timeout 10 bash -c "exec 3<>/dev/tcp/$ip/22"
open4=$(awk '$2 ~ /^(ALLOW|LIMIT)$/ {print $1}' <<<"$ufw" | sort | paste -sd' ')
open6=$(awk '$2 == "(v6)" && $3 ~ /^(ALLOW|LIMIT)$/ {print $1}' <<<"$ufw" | sort | paste -sd' ')
check "only SSH, 80 and 443 come in over IPv4: $open4" is "$open4" '22/tcp 443/tcp 443/udp 80/tcp'
check "and over IPv6" is "$open6" "$open4"
check "fail2ban watches SSH" on fail2ban-client status sshd
check "the security updates come every day, with a restart at 04:30 when needed" \
  matches "$(on apt-config dump)" 'Unattended-Upgrade::Automatic-Reboot-Time "04:30"'
check "unattended-upgrades is on" on systemctl is-enabled --quiet unattended-upgrades.service
version=$(on docker version --format '{{.Server.Version}}')
check "Docker $version runs, from Docker's own packages" matches "$version" '^(2[7-9]|[3-9][0-9])\.'
check "with Compose" on docker compose version
check "the time is India's" is "$(on timedatectl show --property=Timezone --value)" Asia/Kolkata
check "the logs are kept small" on test -f /etc/systemd/journald.conf.d/60-amazoo.conf
check "the shop's code is in /srv/amazoo" on git -C /srv/amazoo log -1 --format=%h
check "only root can read the settings" is "$(on stat -c '%a %U' "$env_file")" '600 root'
check "the settings have a new database password" matches "$(on cat "$env_file")" $'\nSHOP_DB_PASSWORD=[0-9a-f]{64}\n'
check "and a new SHOP_STAFF_KEY" matches "$(on cat "$env_file")" $'\nSHOP_STAFF_KEY=[A-Za-z0-9+/]{43}=\n'
check "it says what is next" said 'sudo docker compose up -d --build'

echo "The second run: what is there already stays"
kept="/home/amazoo/.ssh/authorized_keys $env_file /etc/ssh/sshd_config.d/10-amazoo.conf /etc/sudoers.d/90-amazoo-amazoo"
# shellcheck disable=SC2086 # the paths have no spaces
before=$(on sha256sum $kept)
setup --user amazoo
check "it ran to the end again" ran_to_end
check "it wrote no file again" not said '  wrote '
# shellcheck disable=SC2086
check "the keys, the settings, SSH and sudo are as they were" is "$(on sha256sum $kept)" "$before"

echo "The checks"
setup --check
for line in 'SSH: with a key only' 'The user amazoo: signs in with 2 key(s)' 'Firewall: only' 'fail2ban:' \
  'Security updates: every day' "Docker $version" "India's time" 'What the backups need' "The shop's code"; do
  check "--check: $line" said "  ok    $line"
done
check "--check: the settings are still to fill in" said 'NO    Settings to fill in'
check "--check ends with how many things to look at" refused 'to look at.'
