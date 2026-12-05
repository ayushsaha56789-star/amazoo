# What backup.sh and restore.sh share. They read it; it is not run on its own. See docs/backups.md.
# shellcheck shell=bash

# The database of the shop, as compose.yaml makes it.
DB_USER=shop
DB_NAME=shop
# The user that runs the shop's server, as backend.Dockerfile makes it: the photos and films belong to it.
# shellcheck disable=SC2034 # used by restore.sh
MEDIA_OWNER=10001
# The names of the backups: the date and time they were made, in the server's time, and "-safety" for the copies made
# before a restore, which stay on this server only.
# shellcheck disable=SC2034 # used by backup.sh and restore.sh
SET_NAME='^[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{6}(-safety)?$'

BACKUP_SETTINGS=${BACKUP_SETTINGS:-/etc/amazoo/backup.env}

load_settings() {
  if [[ -f $BACKUP_SETTINGS ]]; then
    # shellcheck source=/dev/null
    . "$BACKUP_SETTINGS"
  fi
  : "${BACKUP_PROJECT:=shop}"
  : "${BACKUP_DIR:=/var/backups/amazoo}"
  : "${BACKUP_RECIPIENTS:=/etc/amazoo/backup-recipients.txt}"
  : "${BACKUP_REMOTE:=}"
  : "${BACKUP_KEEP_LOCAL_DAYS:=7}"
  : "${BACKUP_KEEP_REMOTE_DAYS:=30}"
  : "${BACKUP_KEEP_MONTHS:=12}"
  : "${BACKUP_PRUNE_REMOTE:=yes}"
  : "${BACKUP_FULL_MEDIA_DAY:=7}"
  : "${BACKUP_PING_URL:=}"
  : "${BACKUP_SHOP_ENV:=}"
  : "${RCLONE_CONFIG:=/etc/amazoo/rclone.conf}"
  export RCLONE_CONFIG
  BACKUP_REMOTE=${BACKUP_REMOTE%/}
  local number
  for number in BACKUP_KEEP_LOCAL_DAYS BACKUP_KEEP_REMOTE_DAYS BACKUP_KEEP_MONTHS BACKUP_FULL_MEDIA_DAY; do
    [[ ${!number} =~ ^[0-9]+$ ]] || fail "$number in $BACKUP_SETTINGS must be a number."
  done
  ((BACKUP_FULL_MEDIA_DAY >= 1 && BACKUP_FULL_MEDIA_DAY <= 7)) || fail "BACKUP_FULL_MEDIA_DAY is 1 (Monday) to 7 (Sunday)."
}

say() { printf '%s  %s\n' "$(date '+%H:%M:%S')" "$*"; }
warn() { say "Warning: $*" >&2; }
fail() {
  say "Stopped: $*" >&2
  exit 1
}

need() {
  local command
  for command in "$@"; do
    command -v "$command" >/dev/null || fail "$command is missing on this server. See \"Setting it up\" in docs/backups.md."
  done
}

# The running container of one service of the shop, found by the labels docker compose gives it. Empty if none runs.
container_of() {
  local ids
  ids=$(docker ps -q --filter "label=com.docker.compose.project=$BACKUP_PROJECT" \
    --filter "label=com.docker.compose.service=$1")
  (($(wc -w <<<"$ids") <= 1)) || fail "More than one container of $1 runs in the project $BACKUP_PROJECT."
  printf '%s' "$ids"
}

database_container() {
  local id
  id=$(container_of database)
  [[ -n $id ]] || fail "The shop's database does not run. Start it first: docker compose up -d"
  printf '%s' "$id"
}

# The volume with the photos and films.
media_volume() {
  local names
  names=$(docker volume ls -q --filter "label=com.docker.compose.project=$BACKUP_PROJECT" \
    --filter "label=com.docker.compose.volume=media")
  [[ -n $names ]] || fail "The shop has no volume for photos and films yet. Start the shop first: docker compose up -d"
  (($(wc -w <<<"$names") == 1)) || fail "The project $BACKUP_PROJECT has more than one volume for photos and films."
  printf '%s' "$names"
}

# Runs SQL in a database container and prints the rows, one per line, the columns divided by |.
sql_in() {
  local container=$1
  shift
  docker exec "$container" psql --username="$DB_USER" --dbname="$DB_NAME" --no-psqlrc --tuples-only --no-align \
    --quiet --set=ON_ERROR_STOP=1 --command="$*"
}

# How many rows a table has, or "-" when there is no such table.
rows_in() {
  sql_in "$1" "select count(*) from $2" 2>/dev/null || printf -- '-\n'
}

# The tables of the shop that a person recognises, for the reports.
# shellcheck disable=SC2034 # used by restore.sh
REPORTED_TABLES=(product orders customer media staff)
reported_name() {
  case $1 in
    product) printf 'products' ;;
    orders) printf 'orders' ;;
    customer) printf 'customer accounts' ;;
    media) printf 'photos and films' ;;
    staff) printf 'staff accounts' ;;
  esac
}

# How many days ago a backup was made, from its name.
days_ago() {
  local made today
  made=$(date -d "${1:0:10}" +%s) || return 1
  today=$(date -d "$(date +%F)" +%s)
  printf '%s' $(((today - made + 43200) / 86400))
}

# A line of a backup's manifest.txt, such as: fact manifest.txt media_base
fact() {
  sed -n "s/^$2=//p" "$1" | head -n 1
}

check_recipients() {
  if [[ ! -s $BACKUP_RECIPIENTS ]] || ! grep -q '^age1' "$BACKUP_RECIPIENTS"; then
    fail "No key to lock the backups with: put the owners' public key (age1...) into $BACKUP_RECIPIENTS. See docs/backups.md."
  fi
}

# Where a backup is kept away from the server: the daily ones, and one a month for longer.
remote_set() {
  printf '%s/%s/%s' "$BACKUP_REMOTE" "$1" "$2"
}

ping_url() {
  [[ -n $BACKUP_PING_URL ]] || return 0
  local url=$BACKUP_PING_URL
  [[ -z ${1:-} ]] || url+="/$1"
  curl -fsS -m 15 --retry 3 -o /dev/null "$url" || warn "Could not tell $BACKUP_PING_URL."
}
