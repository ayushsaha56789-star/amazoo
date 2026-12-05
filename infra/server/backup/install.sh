#!/usr/bin/env bash
# Sets the backups up on the shop's server: the settings in /etc/amazoo, and the timer that backs the shop up every
# night at 02:30 India time. It can be run again: settings already there are kept. See docs/backups.md.
#
#   sudo ./install.sh
set -Eeuo pipefail
umask 077
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source-path=SCRIPTDIR source=lib.sh
. "$here/lib.sh"
trap 'say "Failed: $BASH_COMMAND (line $LINENO)" >&2' ERR

((EUID == 0)) || fail "Run it as root: sudo $0"
command -v systemctl >/dev/null || fail "This server has no systemd."
need docker age age-keygen rclone flock sha256sum curl
[[ $here != *[[:space:]]* ]] || fail "The folder $here has a space in its name: systemd cannot run scripts from it."

install -d -m 700 /etc/amazoo
if [[ -e $BACKUP_SETTINGS ]]; then
  say "The settings in $BACKUP_SETTINGS are kept."
else
  install -m 600 "$here/backup.env.example" "$BACKUP_SETTINGS"
  say "Made the settings: $BACKUP_SETTINGS"
fi
load_settings
if [[ ! -e $BACKUP_RECIPIENTS ]]; then
  printf '%s\n' "# The owners' public key: the line age1... from their own computer. One key per line." >"$BACKUP_RECIPIENTS"
  chmod 600 "$BACKUP_RECIPIENTS"
fi
install -d -m 700 "$BACKUP_DIR"

for unit in amazoo-backup.service amazoo-backup.timer; do
  sed "s|@BACKUP_FOLDER@|$here|g" "$here/$unit" >"/etc/systemd/system/$unit.new"
  chmod 644 "/etc/systemd/system/$unit.new"
  mv "/etc/systemd/system/$unit.new" "/etc/systemd/system/$unit"
done
systemctl daemon-reload
systemctl enable --now amazoo-backup.timer 2>/dev/null
say "The timer is on. The next backup: $(systemctl show --property=NextElapseUSecRealtime --value amazoo-backup.timer)"

steps=()
grep -q '^age1' "$BACKUP_RECIPIENTS" || steps+=("The owners make their key pair on their own computer, not on this server:
       age-keygen -o amazoo-backup-key.txt
     They keep that file in two safe places: no backup can be opened without it. The line \"# public key: age1...\"
     it shows goes here:
       echo 'age1...' | sudo tee -a $BACKUP_RECIPIENTS")
[[ -n $BACKUP_REMOTE ]] || steps+=("The place away from the server: log in to it with
       sudo rclone config --config $RCLONE_CONFIG
     and put its name and a folder into $BACKUP_SETTINGS, such as BACKUP_REMOTE=b2:amazoo-backups")
[[ -n $BACKUP_PING_URL ]] || steps+=("So that the owners hear when a night's backup did not come: BACKUP_PING_URL in $BACKUP_SETTINGS")
steps+=("The first backup now:  sudo systemctl start amazoo-backup.service
     and what it said:      journalctl -u amazoo-backup -n 100")
steps+=("Then a practice restore:  sudo $here/restore.sh practice")

echo
echo "Next:"
for i in "${!steps[@]}"; do
  printf '  %d. %s\n' $((i + 1)) "${steps[$i]}"
done
