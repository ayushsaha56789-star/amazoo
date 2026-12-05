#!/usr/bin/env bash
# Backs up the shop: the database, the photos and films, and the shop's settings (the .env file). Everything is
# locked with the owners' key before it is written, so only the owners can open it, and it is sent to a place away
# from this server. See docs/backups.md.
#
#   sudo ./backup.sh            what the timer runs every night
#   sudo ./backup.sh --full     with all photos and films, not only those that changed since the last full copy
#   sudo ./backup.sh --safety   a full copy that stays on this server only, such as before a restore
set -Eeuo pipefail
umask 077
export LC_ALL=C
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source-path=SCRIPTDIR source=lib.sh
. "$here/lib.sh"

full=no
safety=no
for arg in "$@"; do
  case $arg in
    --full) full=yes ;;
    --safety) safety=yes full=yes ;;
    *) fail "Unknown: $arg. Use --full or --safety, or nothing." ;;
  esac
done

load_settings
[[ $safety == no ]] || BACKUP_PING_URL=
need docker age flock sha256sum
[[ -z $BACKUP_REMOTE || $safety == yes ]] || need rclone
[[ -z $BACKUP_PING_URL ]] || need curl
check_recipients
mkdir -p "$BACKUP_DIR/sets" "$BACKUP_DIR/state" "$BACKUP_DIR/work"
chmod 700 "$BACKUP_DIR"
if [[ ${BACKUP_LOCK_HELD:-} != yes ]]; then
  exec 9>"$BACKUP_DIR/.lock"
  flock -n 9 || fail "Another backup or restore runs right now."
fi

cid=
work=
partial=
finish() {
  local status=$?
  [[ -z $cid ]] || docker rm -f -v "$cid" >/dev/null 2>&1 || true
  [[ -z $work ]] || rm -rf "$work"
  if ((status != 0)); then
    [[ -z $partial ]] || rm -rf "$partial"
    ping_url fail
    say "The backup did not finish." >&2
  fi
}
trap finish EXIT
trap 'say "Failed: $BASH_COMMAND (line $LINENO)" >&2' ERR

db=$(database_container)
image=$(docker inspect -f '{{.Image}}' "$db")
volume=$(media_volume)
stamp=$(date '+%Y-%m-%d_%H%M%S')
[[ $safety == no ]] || stamp+=-safety
set_dir=$BACKUP_DIR/sets/$stamp
partial=$set_dir.partial
[[ ! -e $set_dir && ! -e $partial ]] ||
  { partial=; fail "A backup named $stamp is there already. Try again in a moment."; }
work=$BACKUP_DIR/work/$stamp
mkdir -p "$partial" "$work"
ping_url start
say "Backing up the shop into $set_dir"

# Photos and films: in full once a week, and on the other days what changed since then. The copy in full that the
# others build on is the "base"; state/media.snar is tar's list of what it held.
base=$(cat "$BACKUP_DIR/state/media.base" 2>/dev/null || true)
kind=changes
if [[ $full == yes || -z $base || ! -s $BACKUP_DIR/state/media.snar || ! -d $BACKUP_DIR/sets/$base ]] ||
  (($(date +%u) == BACKUP_FULL_MEDIA_DAY)) || (($(days_ago "$base") >= 7)); then
  kind=full
fi
read -r media_files media_bytes < <(docker run --rm --network none -v "$volume:/media:ro" "$image" sh -c \
  'find /media -mindepth 1 -path "/media/new-*" -prune -o -type f -printf "%s\n" | awk "{n++; b+=\$1} END {print n+0, b+0}"') || true
[[ $media_files =~ ^[0-9]+$ && $media_bytes =~ ^[0-9]+$ ]] || fail "Could not look at the photos and films."

# Enough room on the disk, before anything is written: the photos and films in full, and a margin for the database.
database_bytes=$(sql_in "$db" "select pg_database_size(current_database())")
needed=$((database_bytes + 1024 * 1024 * 1024))
[[ $kind == changes ]] || needed=$((needed + media_bytes))
free=$(df --output=avail -B1 "$BACKUP_DIR" | tail -n 1)
((free >= needed)) || fail "Not enough room on the disk for the backup: $((needed / 1048576)) MB needed, \
$((free / 1048576)) MB free in $BACKUP_DIR. Make room, or move the shop to a larger disk."

# 1. The database, first: every photo or film it knows was written in full before, so the copy of the photos and
# films taken next holds them all.
say "The database ($((database_bytes / 1048576)) MB in use)..."
docker exec "$db" pg_dump --username="$DB_USER" --dbname="$DB_NAME" --format=custom >"$work/database.dump"
tables=$(docker exec -i "$db" pg_restore --list <"$work/database.dump" | grep -c ' TABLE DATA ' || true)
((tables > 0)) || fail "The copy of the database holds no tables."
postgres=$(sql_in "$db" "show server_version")
schema=$(sql_in "$db" "select version from flyway_schema_history where success and version is not null
  order by installed_rank desc limit 1" 2>/dev/null || true)
table_names=$(sql_in "$db" "select coalesce(string_agg(tablename, ',' order by tablename), '') from pg_tables
  where schemaname = 'public'")
age --encrypt --recipients-file "$BACKUP_RECIPIENTS" --output "$partial/database.dump.age" "$work/database.dump"
rm -f "$work/database.dump"

# 2. The photos and films, by tar in a container of the database's image, which is on the server already. Without
# the folders of uploads that are still being made (new-...). tar ends with 1 when a file changed while it was read:
# it then is in the next backup.
say "The photos and films ($kind; $media_files files, $((media_bytes / 1048576)) MB in all)..."
cid=$(docker create --network none -v "$volume:/media:ro" "$image" sh -c \
  'tar --create --file=- --listed-incremental=/tmp/media.snar --no-check-device --numeric-owner \
     --exclude="./new-*" --directory=/media . ; s=$?; [ "$s" -le 1 ] || exit "$s"')
[[ $kind == full ]] || docker cp "$BACKUP_DIR/state/media.snar" "$cid:/tmp/media.snar" >/dev/null
docker start --attach "$cid" | age --encrypt --recipients-file "$BACKUP_RECIPIENTS" --output "$partial/media-$kind.tar.age"
docker cp "$cid:/tmp/media.snar" "$work/media.snar" >/dev/null
docker rm -v "$cid" >/dev/null
cid=

# 3. The shop's settings: the .env file next to compose.yaml. Without it the staff's phone apps would have to be
# set up again.
shop_env=$BACKUP_SHOP_ENV
[[ -n $shop_env ]] ||
  shop_env="$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project.working_dir"}}' "$db")/.env"
if [[ -r $shop_env ]]; then
  age --encrypt --recipients-file "$BACKUP_RECIPIENTS" --output "$partial/settings.env.age" "$shop_env"
else
  warn "No settings file at $shop_env: the backup is without the shop's settings."
fi

{
  echo "# A backup of the shop. The files ending in .age are locked with the owners' key: see docs/backups.md."
  echo "made=$(date --iso-8601=seconds)"
  echo "postgres=$postgres"
  echo "schema=$schema"
  echo "tables=$table_names"
  echo "media=$kind"
  echo "media_base=$([[ $kind == full ]] || printf '%s' "$base")"
  echo "media_files=$media_files"
  echo "media_bytes=$media_bytes"
} >"$partial/manifest.txt"
(cd "$partial" && sha256sum -- *.age manifest.txt >SHA256SUMS)
mv "$partial" "$set_dir"
partial=
if [[ $kind == full && $safety == no ]]; then
  mv "$work/media.snar" "$BACKUP_DIR/state/media.snar"
  printf '%s\n' "$stamp" >"$BACKUP_DIR/state/media.base"
fi
say "Made: $(du -sh "$set_dir" | cut -f1) in $set_dir"
[[ $safety == no ]] || exit 0

# 4. Away from the server, with any backups an earlier night could not send. Once there and checked, the photos and
# films leave this server's disk; the database and the settings stay here for BACKUP_KEEP_LOCAL_DAYS days.
send() {
  local name=$1 there
  there=$(remote_set daily "$name")
  say "Sending $name away from the server..."
  rclone copy --retries 5 --low-level-retries 20 "$BACKUP_DIR/sets/$name" "$there"
  rclone check --one-way --quiet "$BACKUP_DIR/sets/$name" "$there"
  touch "$BACKUP_DIR/sets/$name.sent"
  rm -f "$BACKUP_DIR/sets/$name"/media-*.tar.age
  # the first backup of a month with the photos and films in full is also kept as the month's backup
  local months
  months=$(rclone lsf --dirs-only "$BACKUP_REMOTE/monthly/" 2>/dev/null || true)
  if grep -qx 'media=full' "$BACKUP_DIR/sets/$name/manifest.txt" && ! grep -q "^${name:0:7}" <<<"$months"; then
    say "Keeping $name as the backup of ${name:0:7}."
    rclone copy --retries 5 "$there" "$(remote_set monthly "$name")"
  fi
}

if [[ -n $BACKUP_REMOTE ]]; then
  for dir in "$BACKUP_DIR"/sets/*/; do
    name=$(basename "$dir")
    [[ $name =~ $SET_NAME && $name != *-safety && ! -e $BACKUP_DIR/sets/$name.sent ]] || continue
    send "$name"
  done
else
  warn "No place away from the server is set (BACKUP_REMOTE): the backup is on this server only."
fi

# 5. Old backups go. A backup is kept for its days, and so is the full copy of the photos and films it builds on.
keep_with_base() {
  local name=$1 manifest=$2
  keep[$name]=1
  local base_of
  base_of=$(fact "$manifest" media_base)
  [[ -z $base_of ]] || keep[$base_of]=1
}
declare -A keep=()
current_base=$(cat "$BACKUP_DIR/state/media.base" 2>/dev/null || true)
[[ -z $current_base ]] || keep[$current_base]=1
for dir in "$BACKUP_DIR"/sets/*/; do
  name=$(basename "$dir")
  [[ $name =~ $SET_NAME ]] || continue
  (($(days_ago "$name") >= BACKUP_KEEP_LOCAL_DAYS)) || keep_with_base "$name" "$dir/manifest.txt"
done
for dir in "$BACKUP_DIR"/sets/*/; do
  name=$(basename "$dir")
  [[ $name =~ $SET_NAME && -z ${keep[$name]:-} ]] || continue
  rm -rf "$BACKUP_DIR/sets/$name" "$BACKUP_DIR/sets/$name.sent"
  say "Removed the backup $name from this server."
done
find "$BACKUP_DIR/sets" -maxdepth 1 -name '*.partial' -mmin +1440 -exec rm -rf {} +

if [[ -n $BACKUP_REMOTE && $BACKUP_PRUNE_REMOTE == yes ]]; then
  # Away from the server the manifests are not read: a backup of changes builds on the newest full copy before it.
  mapfile -t names < <(rclone lsf --dirs-only "$BACKUP_REMOTE/daily/" | tr -d / | grep -E "$SET_NAME" | sort)
  mapfile -t fulls < <(rclone lsf --files-only --recursive --include '*/media-full.tar.age' "$BACKUP_REMOTE/daily/" |
    cut -d/ -f1 | sort)
  declare -A keep=()
  for name in "${names[@]}"; do
    (($(days_ago "$name") < BACKUP_KEEP_REMOTE_DAYS)) || continue
    keep[$name]=1
    for full_name in "${fulls[@]}"; do [[ $full_name > $name ]] || base_of=$full_name; done
    [[ -z ${base_of:-} ]] || keep[$base_of]=1
    base_of=
  done
  ((${#fulls[@]} == 0)) || keep[${fulls[-1]}]=1
  for name in "${names[@]}"; do
    [[ -z ${keep[$name]:-} ]] || continue
    rclone purge "$(remote_set daily "$name")"
    say "Removed the backup $name away from the server."
  done
  while read -r name; do
    [[ $name =~ $SET_NAME ]] || continue
    (($(days_ago "$name") > BACKUP_KEEP_MONTHS * 31)) || continue
    rclone purge "$(remote_set monthly "$name")"
    say "Removed the month's backup $name away from the server."
  done < <(rclone lsf --dirs-only "$BACKUP_REMOTE/monthly/" 2>/dev/null | tr -d /)
fi

printf '%s\n' "$stamp" >"$BACKUP_DIR/last-backup"
last_practice=$(awk '$3 == "practice" && $5 == "OK" { day = $1 } END { print day }' "$BACKUP_DIR/practice.log" 2>/dev/null ||
  true)
if [[ -z $last_practice ]] || (($(days_ago "$last_practice") > 35)); then
  warn "No practice restore in the last month. Once a month: sudo $here/restore.sh practice (see docs/backups.md)."
fi
ping_url
say "Done."
