#!/usr/bin/env bash
# Sets up a new server for the shop: a user to sign in with (with an SSH key only: root and passwords cannot sign in
# any more), a firewall, fail2ban, the daily security updates, Docker, India's time, swap, the tools of the backups,
# and the shop's code in /srv/amazoo with a settings file. It can be run again: what is there already is kept. At the
# end it shows its checks. See docs/new-server.md.
#
#   sudo bash setup-vps.sh --user amazoo --key 'ssh-ed25519 AAAA... name'
#
#   --user NAME   the user to sign in with (amazoo); a user that is there already is kept as it is
#   --key KEY     a public key for that user: its line, such as 'ssh-ed25519 AAAA... name', or a file with such lines.
#                 It can be given more than once. The keys root has already are added too.
#   --swap SIZE   swap on the disk, when the server has none (2G); 0 for none
#   --check       only shows the checks, and changes nothing
#
# For Ubuntu 24.04 LTS or newer, or Debian 12 or newer, on a virtual server of its own (KVM).
set -Eeuo pipefail
export LC_ALL=C DEBIAN_FRONTEND=noninteractive NEEDRESTART_MODE=a
umask 022

user=amazoo
keys=()
swap=2G
check_only=no
folder=/srv/amazoo
repository=https://github.com/ayushsaha56789-star/amazoo.git
restart_time=04:30
# the key Docker signs its packages with, as https://docs.docker.com/engine/install/ubuntu/ gives it
docker_key=9DC858229FC7DD38854AE2D88D81803C0EBFCD88
# a public key, with or without the options an authorized_keys line can have before it
key_line='(sk-)?(ssh-(ed25519|rsa)|ecdsa-sha2-nistp(256|384|521))(@openssh\.com)? [A-Za-z0-9+/]+={0,3}( [^[:cntrl:]]*)?$'

say() { printf '%s\n' "$*"; }
step() { printf '\n== %s\n' "$*"; }
warn() { printf 'Warning: %s\n' "$*" >&2; }
fail() { printf 'Stopped: %s\n' "$*" >&2; exit 1; }
usage() { awk 'NR > 1 && !/^#/ {exit} NR > 1 {sub(/^# ?/, ""); print}' "$0"; }
trap 'printf "Failed: %s (line %s)\n" "$BASH_COMMAND" "$LINENO" >&2' ERR

while (($#)); do
  case $1 in
    --user | --key | --swap)
      (($# >= 2)) || fail "$1 needs a value. See: $0 --help"
      case $1 in
        --user) user=$2 ;;
        --key) keys+=("$2") ;;
        --swap) swap=$2 ;;
      esac
      shift 2
      ;;
    --check) check_only=yes && shift ;;
    -h | --help) usage && exit 0 ;;
    *) fail "Not known: $1. See: $0 --help" ;;
  esac
done
[[ $user =~ ^[a-z_][a-z0-9_-]{0,31}$ && $user != root ]] ||
  fail "The user name $user cannot be used: small letters, digits, - and _ only, and not root."
[[ $swap =~ ^(0|[1-9][0-9]*[MG])$ ]] || fail "The swap is a size such as 2G or 512M, or 0 for none."

((EUID == 0)) || fail "Run it as root: sudo bash $0"
[[ -r /etc/os-release ]] || fail "This system does not say what it is (no /etc/os-release)."
# shellcheck source=/dev/null
. /etc/os-release
case ${ID-} in
  ubuntu | debian) ;;
  *) fail "This is for Ubuntu or Debian, not ${PRETTY_NAME:-this system}." ;;
esac
codename=${UBUNTU_CODENAME:-${VERSION_CODENAME-}}
[[ -n $codename ]] || fail "This system does not give its code name (VERSION_CODENAME in /etc/os-release)."
[[ -d /run/systemd/system ]] || fail "This server does not run systemd."

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

home_of() { getent passwd "$1" | cut -d: -f6; }
# installed PACKAGE: whether the package is on the server
installed() { [[ $(dpkg-query -W -f='${Status}' "$1" 2>/dev/null) == *' ok installed' ]]; }

# Writes what comes in to FILE with MODE, unless the file holds that already. Afterwards wrote says whether it did.
wrote=no
put() {
  local file=$1 mode=$2
  install -d -m 755 "${file%/*}"
  cat >"$work/put"
  if [[ -f $file ]] && cmp -s "$work/put" "$file"; then
    chmod "$mode" "$file"
    wrote=no
    return
  fi
  install -m "$mode" "$work/put" "$file"
  wrote=yes
  say "  wrote $file"
}

# The network interface of the way out to the internet.
outside_interface() {
  local route
  route=$(ip -6 route show default 2>/dev/null || true)
  [[ -n $route ]] || route=$(ip -4 route show default 2>/dev/null || true)
  awk '{for (i = 1; i < NF; i++) if ($i == "dev") {print $(i + 1); exit}}' <<<"$route"
}

# The server's own internet addresses, without those of Docker's networks.
addresses() {
  ip "-$1" -o addr show scope global 2>/dev/null |
    awk '$2 !~ /^(docker|br-|veth)/ {sub(/\/.*/, "", $4); if ($4 !~ /^f[cd]/) print $4}' | paste -sd' ' || true
}

checks() {
  local problems=0 sshd_config home count status zone synced version compose bytes tool missing=() door inside
  local periodic=0 restart=false env_file=$folder/infra/server/.env owner empty v4 v6
  ok() { printf '  ok    %s\n' "$*"; }
  no() { printf '  NO    %s\n' "$*"; problems=$((problems + 1)); }
  ssh_value() { awk -v name="$1" '$1 == name {print $2; exit}' <<<"$sshd_config"; }

  printf '\nChecks:\n'
  install -d -m 755 /run/sshd
  sshd_config=$(sshd -T 2>/dev/null || true)
  if [[ $(ssh_value permitrootlogin) == no && $(ssh_value passwordauthentication) == no &&
    $(ssh_value kbdinteractiveauthentication) == no ]]; then
    ok "SSH: with a key only, and not as root"
  else
    no "SSH: root or a password can still sign in. See: sudo sshd -T | grep -iE 'permitroot|authentication'"
  fi

  if id "$user" >/dev/null 2>&1; then
    home=$(home_of "$user")
    count=0
    [[ ! -f $home/.ssh/authorized_keys ]] ||
      count=$(ssh-keygen -l -f "$home/.ssh/authorized_keys" 2>/dev/null | wc -l || true)
    if ((count == 0)); then
      no "The user $user has no SSH key in $home/.ssh/authorized_keys"
    elif [[ " $(id -nG "$user") " != *' sudo '* ]]; then
      no "The user $user is not in the group sudo"
    else
      ok "The user $user: signs in with $count key(s), and may use sudo"
    fi
  else
    no "There is no user $user"
  fi

  status=$(ufw status 2>/dev/null || true)
  if [[ $status == *'Status: active'* && $status == *'80/tcp'* && $status == *'443/tcp'* && $status == *'(v6)'* ]]; then
    ok "Firewall: only $(awk '$2 ~ /^(ALLOW|LIMIT)$/ && $1 ~ /^[0-9]/ && $0 !~ /\(v6\)/ {print $1}' <<<"$status" |
      paste -sd' ') come in, for IPv4 and IPv6"
  else
    no "Firewall: not on, or the shop's ports 80 and 443 are not open for IPv4 and IPv6. See: sudo ufw status"
  fi

  if command -v fail2ban-client >/dev/null; then
    for _ in 1 2 3 4 5 6 7 8 9 10; do
      ! fail2ban-client status sshd >/dev/null 2>&1 || break
      sleep 1
    done
  fi
  if fail2ban-client status sshd >/dev/null 2>&1; then
    ok "fail2ban: an address that fails to sign in 5 times waits an hour"
  else
    no "fail2ban does not watch SSH. See: sudo systemctl status fail2ban"
  fi

  eval "$(apt-config shell periodic APT::Periodic::Unattended-Upgrade restart Unattended-Upgrade::Automatic-Reboot)"
  if [[ $periodic == 1 ]] && installed unattended-upgrades; then
    if [[ $restart == true ]]; then
      ok "Security updates: every day; when one needs a restart, at $restart_time"
    else
      ok "Security updates: every day; restarts are left to you"
    fi
  else
    no "No security updates by themselves (unattended-upgrades)"
  fi

  version=$(docker version --format '{{.Server.Version}}' 2>/dev/null || true)
  compose=$(docker compose version --short 2>/dev/null || true)
  if [[ $version =~ ^([0-9]+)\. ]] && ((BASH_REMATCH[1] >= 27)) && [[ -n $compose ]]; then
    ok "Docker $version, with Compose $compose"
  else
    no "Docker 27 or newer, with Compose, is not running here (${version:-no Docker})"
  fi

  zone=$(timedatectl show --property=Timezone --value 2>/dev/null || true)
  synced=$(timedatectl show --property=NTPSynchronized --value 2>/dev/null || true)
  if [[ $zone == Asia/Kolkata && $synced == yes ]]; then
    ok "India's time, kept right by the internet: $(date '+%H:%M')"
  elif [[ $zone == Asia/Kolkata ]]; then
    ok "India's time: $(date '+%H:%M'), not yet compared with the internet's"
  else
    no "The time zone is ${zone:-not known}, not India's (Asia/Kolkata)"
  fi

  bytes=$(swapon --show --noheadings --bytes --output=SIZE 2>/dev/null | awk '{s += $1} END {print s + 0}' || true)
  if ((bytes > 0)); then
    ok "Swap: $((bytes / 1048576)) MB"
  elif [[ $swap == 0 ]]; then
    ok "No swap, as asked"
  else
    no "No swap: when memory runs short, the server stops parts of the shop"
  fi

  for tool in age age-keygen rclone curl flock sha256sum git; do
    command -v "$tool" >/dev/null || missing+=("$tool")
  done
  if ((${#missing[@]} == 0)); then
    ok "What the backups need: age $(age --version 2>/dev/null || true), rclone $(rclone version 2>/dev/null |
      awk 'NR == 1 {print $2}' || true), curl"
  else
    no "Missing: ${missing[*]}"
  fi

  if [[ -d $folder/.git ]]; then
    ok "The shop's code: $folder, at $(git -C "$folder" log -1 --format='%h of %cs' 2>/dev/null || echo '?')"
  else
    no "The shop's code is not in $folder"
  fi

  if [[ ! -f $env_file ]]; then
    no "No settings file: $env_file"
  else
    owner=$(stat -c '%a %U' "$env_file")
    empty=$(awk -F= '/^(SHOP_ADDRESS|ADMIN_ADDRESS|SHOP_DB_PASSWORD|SHOP_STAFF_KEY|TEST_USER|TEST_PASSWORD_HASH)=/ &&
      ($2 == "" || $2 ~ /shop\.example$/) {print $1}' "$env_file" | paste -sd' ' || true)
    if [[ $owner != '600 root' ]]; then
      no "Others can read the settings ($owner): sudo chown root: $env_file && sudo chmod 600 $env_file"
    elif [[ -n $empty ]]; then
      no "Settings to fill in, in $env_file: $empty"
    else
      ok "The settings: $env_file, which only root can read"
    fi
  fi

  v4=$(addresses 4)
  v6=$(addresses 6)
  if [[ -n $v6 ]]; then
    ok "Addresses: $v4 $v6"
  else
    no "No IPv6 address: ask the provider to turn IPv6 on (see docs/new-server.md). IPv4: ${v4:-none}"
  fi

  door=$(docker ps -q --filter label=com.docker.compose.project=shop --filter label=com.docker.compose.service=door \
    2>/dev/null || true)
  if [[ -n $door ]]; then
    inside=$(docker exec "${door%%$'\n'*}" ip -6 addr 2>/dev/null || true)
    if [[ $inside == *'scope global'* ]]; then
      ok "The shop runs, and its door has an IPv6 address inside Docker"
    else
      no "The shop's door has no IPv6 address inside Docker: see \"IPv6\" in docs/new-server.md"
    fi
  fi

  if ((problems == 0)); then
    say "All is well."
  else
    say "$problems to look at."
  fi
  return "$problems"
}

if [[ $check_only == yes ]]; then
  if checks; then exit 0; else exit 1; fi
fi

if virtual=$(systemd-detect-virt --container 2>/dev/null); then
  warn "This server is a container ($virtual), not a virtual server of its own: Docker may not work in it. The shop" \
    "needs one of its own (KVM)."
fi
memory=$(awk '/^MemTotal:/ {print int($2 / 1024)}' /proc/meminfo)
((memory >= 1800)) || warn "The server has $memory MB of memory: the shop needs 2 GB, and 4 GB builds it faster."
free=$(df -P --block-size=1G / | awk 'NR == 2 {print $4}')
((free >= 15)) || warn "Only $free GB are free on the disk: the shop needs 20 GB or more."

# The keys first, before anything changes: without one, nobody could sign in once root cannot.
for key in "${keys[@]}"; do
  [[ $key == *[[:space:]]* || -f $key ]] ||
    fail "--key $key: there is no such file, and it is not a key's line such as 'ssh-ed25519 AAAA... name'."
done
key_files=(/root/.ssh/authorized_keys)
[[ -z ${SUDO_USER-} || $SUDO_USER == root ]] || key_files+=("$(home_of "$SUDO_USER")/.ssh/authorized_keys")
{
  for key in "${keys[@]}"; do
    if [[ $key == *[[:space:]]* ]]; then printf '%s\n' "$key"; else cat -- "$key" && echo; fi
  done
  for file in "${key_files[@]}"; do
    [[ ! -f $file ]] || { cat -- "$file" && echo; }
  done
} | { grep -oE "$key_line" || true; } | awk '!seen[$2]++' >"$work/candidates"
new_keys=()
while IFS= read -r line; do
  printf '%s\n' "$line" >"$work/key.pub"
  if ssh-keygen -l -f "$work/key.pub" >/dev/null 2>&1; then
    new_keys+=("$line")
  else
    warn "Not a key, so left out: ${line:0:50}..."
  fi
done <"$work/candidates"
user_home=$(home_of "$user" || true)
had=0
[[ -z $user_home || ! -f $user_home/.ssh/authorized_keys ]] ||
  had=$(ssh-keygen -l -f "$user_home/.ssh/authorized_keys" 2>/dev/null | wc -l || true)
((${#new_keys[@]} + had > 0)) || fail "There is no SSH key to sign in with. On your own computer, once:
  ssh-keygen -t ed25519
then give the line in the file .ssh/id_ed25519.pub here:
  sudo bash $0 --user $user --key 'ssh-ed25519 AAAA... name'"

step "Updates and packages"
command -v cloud-init >/dev/null && cloud-init status --wait >/dev/null 2>&1 || true
apt_get() {
  apt-get -q -y -o DPkg::Lock::Timeout=600 -o Dpkg::Options::=--force-confdef -o Dpkg::Options::=--force-confold "$@"
}
apt_get update
apt_get upgrade
apt_get install ca-certificates curl gnupg git openssl sudo iproute2 procps ufw fail2ban python3-systemd \
  unattended-upgrades age rclone

step "Time, logs, swap"
timedatectl set-timezone Asia/Kolkata
timedatectl set-ntp true 2>/dev/null || true
put /etc/systemd/journald.conf.d/60-amazoo.conf 644 <<'EOF'
# The shop (setup-vps.sh): the system's logs take at most 1 GB, and are kept for a month.
[Journal]
SystemMaxUse=1G
MaxRetentionSec=1month
EOF
[[ $wrote == no ]] || systemctl restart systemd-journald

if [[ $swap != 0 && -z $(swapon --show --noheadings) ]]; then
  case $swap in
    *G) megabytes=$((${swap%G} * 1024)) ;;
    *) megabytes=${swap%M} ;;
  esac
  if [[ -e /swapfile ]]; then
    warn "/swapfile is there, but not in use: left as it is."
  elif (($(df -P --block-size=1M / | awk 'NR == 2 {print $4}') < megabytes + 5120)); then
    warn "Not enough room on the disk for $swap of swap: none made."
  else
    fallocate -l "${megabytes}M" /swapfile 2>/dev/null || dd if=/dev/zero of=/swapfile bs=1M count="$megabytes" status=none
    chmod 600 /swapfile
    mkswap /swapfile >/dev/null
    if swapon /swapfile; then
      grep -qE '^/swapfile[[:space:]]' /etc/fstab || printf '/swapfile none swap sw 0 0\n' >>/etc/fstab
      say "  made $swap of swap: /swapfile"
    else
      warn "This server does not allow swap: /swapfile is not used."
    fi
  fi
fi

interface=$(outside_interface)
{
  printf '%s\n' '# The shop (setup-vps.sh): use the swap only when memory runs short' 'vm.swappiness = 10'
  # Docker turns IPv6 forwarding on for the shop's network. A server that learns its IPv6 way out from the
  # provider's router would then stop listening to the router; 2 makes it go on.
  if [[ -n $interface && $interface != *.* && $(cat "/proc/sys/net/ipv6/conf/$interface/accept_ra" 2>/dev/null) == [12] ]]; then
    printf '%s\n' "# the server goes on learning its IPv6 way out when Docker forwards IPv6" \
      "net.ipv6.conf.$interface.accept_ra = 2"
  fi
} >"$work/sysctl"
put /etc/sysctl.d/60-amazoo.conf 644 <"$work/sysctl"
[[ $wrote == no ]] || sysctl -q -p /etc/sysctl.d/60-amazoo.conf

step "The user $user"
if ! id "$user" >/dev/null 2>&1; then
  useradd --create-home --shell /bin/bash "$user"
  # no password at all, so only a key lets one in
  usermod --password '*' "$user"
  say "  made the user $user"
fi
usermod -a -G sudo "$user"
printf '%s\n' "# The shop (setup-vps.sh): $user signs in with a key only, so sudo asks for no password." \
  "$user ALL=(ALL:ALL) NOPASSWD:ALL" >"$work/sudoers"
visudo -c -q -f "$work/sudoers" || fail "sudo did not take the line for $user."
put "/etc/sudoers.d/90-amazoo-$user" 440 <"$work/sudoers"

home=$(home_of "$user")
install -d -m 700 "$home/.ssh"
keys_file=$home/.ssh/authorized_keys
[[ -e $keys_file ]] || : >"$keys_file"
[[ ! -s $keys_file || -z $(tail -c 1 "$keys_file") ]] || echo >>"$keys_file"
for line in "${new_keys[@]}"; do
  read -r _ blob _ <<<"$line"
  if ! grep -qF -- "$blob" "$keys_file"; then
    printf '%s\n' "$line" >>"$keys_file"
    printf '%s\n' "$line" >"$work/key.pub"
    say "  $user may sign in with the key $(ssh-keygen -l -f "$work/key.pub" | awk '{$1 = ""; print substr($0, 2)}')"
  fi
done
chmod 600 "$keys_file"
chown -R "$user:" "$home/.ssh"

step "SSH: with a key only, and not as root"
grep -qiE '^[[:space:]]*Include[[:space:]]+/etc/ssh/sshd_config\.d/\*\.conf' /etc/ssh/sshd_config ||
  fail "/etc/ssh/sshd_config does not read the folder /etc/ssh/sshd_config.d: SSH was left as it is."
sshd_file=/etc/ssh/sshd_config.d/10-amazoo.conf
[[ ! -f $sshd_file ]] || cp -p "$sshd_file" "$work/sshd.old"
put "$sshd_file" 644 <<'EOF'
# The shop (setup-vps.sh): sign in with a key only, and not as root. For each setting sshd takes the first value it
# finds, so this file comes before those of the provider, such as 50-cloud-init.conf.
PermitRootLogin no
PasswordAuthentication no
KbdInteractiveAuthentication no
PubkeyAuthentication yes
AuthenticationMethods publickey
X11Forwarding no
EOF
if [[ $wrote == yes ]]; then
  install -d -m 755 /run/sshd
  if ! sshd -t; then
    if [[ -f $work/sshd.old ]]; then cp -p "$work/sshd.old" "$sshd_file"; else rm -f "$sshd_file"; fi
    fail "sshd did not take the new settings: SSH was left as it was."
  fi
  systemctl try-reload-or-restart ssh.service
fi

step "Firewall"
if grep -q '^IPV6=no' /etc/default/ufw; then
  sed -i 's/^IPV6=no/IPV6=yes/' /etc/default/ufw
  ufw_reload=yes
fi
install -d -m 755 /run/sshd
ssh_ports=$(sshd -T 2>/dev/null | awk '$1 == "port" {print $2}' | sort -u || true)
ssh_open='a few new connections at a time from one address'
# has_rule ACTIONS PORT: whether the firewall was given such a rule for PORT/tcp, such as: has_rule 'limit|allow' 22
has_rule() {
  local added
  added=$(ufw show added)
  grep -qE "^ufw ($1) $2/tcp( |\$)" <<<"$added"
}
for port in ${ssh_ports:-22}; do
  ufw limit "$port/tcp" comment 'SSH' >/dev/null 2>&1 || true
  # Without the system's part that counts connections (xt_recent), ufw leaves a "limit" out and only says so. SSH
  # must stay open, or nobody could sign in again: then it is let in, and fail2ban alone shuts out who guesses.
  if ! has_rule limit "$port"; then
    ufw allow "$port/tcp" comment 'SSH' >/dev/null
    warn "This server cannot limit new SSH connections, so SSH ($port) is simply open; fail2ban still shuts out" \
      "addresses that fail to sign in."
    ssh_open='open, as this server cannot limit new connections'
  fi
  has_rule 'limit|allow' "$port" ||
    fail "The firewall has no rule for SSH ($port) and would shut everybody out: it was not turned on."
done
ufw allow 80/tcp comment 'the shop' >/dev/null
ufw allow 443/tcp comment 'the shop' >/dev/null
ufw allow 443/udp comment 'the shop, HTTP/3' >/dev/null
ufw default deny incoming >/dev/null
ufw default allow outgoing >/dev/null
ufw --force enable >/dev/null
[[ -z ${ufw_reload-} ]] || ufw reload >/dev/null
say "  open: SSH (${ssh_ports:-22}, $ssh_open), and the shop (80 and 443)"

step "fail2ban"
put /etc/fail2ban/jail.d/amazoo.local 644 <<'EOF'
# The shop (setup-vps.sh): an address that fails to sign in 5 times in 10 minutes waits an hour. It reads the
# journal, as not every server writes /var/log/auth.log.
[sshd]
enabled = true
backend = systemd
maxretry = 5
findtime = 10m
bantime = 1h
EOF
systemctl enable fail2ban.service >/dev/null 2>&1
if [[ $wrote == yes ]] || ! systemctl is-active --quiet fail2ban.service; then
  systemctl restart fail2ban.service
fi

step "Security updates"
put /etc/apt/apt.conf.d/52amazoo 644 <<EOF
// The shop (setup-vps.sh): the security updates come every day by themselves. When one needs a restart, such as a
// new kernel, the server restarts at $restart_time India time, and the shop comes back by itself.
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
Unattended-Upgrade::Automatic-Reboot "true";
Unattended-Upgrade::Automatic-Reboot-Time "$restart_time";
EOF
systemctl enable --now unattended-upgrades.service >/dev/null 2>&1 || true

step "Docker"
if installed docker.io; then
  fail "Docker from ${NAME:-the system}'s own packages (docker.io) is on this server, and the shop needs Docker's own,
version 27 or newer. Take it away first (sudo apt-get remove docker.io docker-compose: what Docker keeps in
/var/lib/docker stays), then run this again."
fi
if ! grep -rqs 'download.docker.com' /etc/apt/sources.list /etc/apt/sources.list.d/; then
  curl -fsSL "https://download.docker.com/linux/$ID/gpg" -o "$work/docker.asc"
  install -d -m 700 "$work/gnupg"
  fingerprint=$(GNUPGHOME=$work/gnupg gpg --show-keys --with-colons "$work/docker.asc" 2>/dev/null |
    awk -F: '$1 == "fpr" {print $10; exit}' || true)
  [[ $fingerprint == "$docker_key" ]] ||
    fail "Docker's packages came with another key than expected (${fingerprint:-none}): stopped, to be safe."
  install -d -m 755 /etc/apt/keyrings
  install -m 644 "$work/docker.asc" /etc/apt/keyrings/docker.asc
  put /etc/apt/sources.list.d/docker.sources 644 <<EOF
Types: deb
URIs: https://download.docker.com/linux/$ID
Suites: $codename
Components: stable
Architectures: $(dpkg --print-architecture)
Signed-By: /etc/apt/keyrings/docker.asc
EOF
  apt_get update || fail "The packages could not be read with Docker's added (see above). If Docker has none for
${PRETTY_NAME:-this system} ($codename) yet, use Ubuntu 24.04 LTS."
fi
apt_get install docker-ce docker-ce-cli containerd.io docker-buildx-plugin docker-compose-plugin
systemctl enable --now containerd.service docker.service >/dev/null 2>&1

step "The shop's code"
if [[ -d $folder/.git ]]; then
  say "  $folder is there already, and is left as it is"
elif [[ -e $folder ]]; then
  warn "$folder is there, but it is not the shop's code (it has no .git): left as it is."
else
  git clone --quiet "$repository" "$folder"
  say "  $folder: the shop's code, from $repository"
fi
env_file=$folder/infra/server/.env
if [[ ! -e $env_file && -f $folder/infra/server/.env.example ]]; then
  (
    umask 077
    sed -e "s|^SHOP_DB_PASSWORD=.*|SHOP_DB_PASSWORD=$(openssl rand -hex 32)|" \
      -e "s|^SHOP_STAFF_KEY=.*|SHOP_STAFF_KEY=$(openssl rand -base64 32)|" \
      "$folder/infra/server/.env.example" >"$env_file.new"
  )
  mv "$env_file.new" "$env_file"
  say "  made the settings $env_file, with a new password for the database and a new SHOP_STAFF_KEY"
fi

checks || true

v4=$(addresses 4)
v6=$(addresses 6)
first=${v4%% *}
where=${first:-the-server}
# on some providers the server only knows its address inside their network: the public one is on their page
if [[ $first =~ ^(10|192\.168|172\.(1[6-9]|2[0-9]|3[01])|100\.(6[4-9]|[7-9][0-9]|1[01][0-9]|12[0-7]))\. ]]; then
  v4="$v4 (inside the provider's network: the public address is on their page)"
  where=the-address-you-used-now
fi
next=("Keep this window open. In a new one, on your own computer:  ssh $user@$where
     and there:  sudo true   (it must say nothing). Only then close this window: root cannot sign in any more.")
[[ ! -e /var/run/reboot-required ]] || next+=("Restart the server once, for the updates:  sudo reboot")
next+=("Fill in the settings:  sudo nano $env_file   (see docs/new-server.md)")
next+=("Point the shop's two addresses here, with the records  A ${v4:-?}  and  AAAA ${v6:-?}")
next+=("Start the shop:  cd $folder/infra/server && sudo docker compose up -d --build")
next+=("The backups, the same day:  sudo $folder/infra/server/backup/install.sh   (see docs/backups.md)")
printf '\nNext:\n'
for i in "${!next[@]}"; do
  printf '  %d. %s\n' $((i + 1)) "${next[$i]}"
done
