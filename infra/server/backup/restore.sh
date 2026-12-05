#!/usr/bin/env bash
# Brings a backup of the shop back. See docs/backups.md.
#
#   sudo ./restore.sh list                 the backups there are, on this server and away from it
#   sudo ./restore.sh practice [NAME]      brings a backup (the newest when no NAME is given) back next to the shop,
#                                          checks it and throws it away again: the shop goes on as it is
#   sudo ./restore.sh real NAME            puts a backup in the place of the shop's database, photos and films
#   sudo ./restore.sh settings NAME        prints the shop's settings (.env) of a backup, such as for a new server
#
#   --key FILE                the owners' secret key (AGE-SECRET-KEY-...) is in FILE; without it, it is asked for
#   --from FOLDER             the backups are in FOLDER, such as backups downloaded by hand
#   --yes-replace-the-shop    with "real": no question before the shop is replaced
set -Eeuo pipefail
umask 077
export LC_ALL=C
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
# shellcheck source-path=SCRIPTDIR source=lib.sh
. "$here/lib.sh"

action=${1:-}
[[ $# -eq 0 ]] || shift
name=
key_file=
from=
yes=no
while (($#)); do
  case $1 in
    --key) key_file=${2:?--key needs a file}; shift 2 ;;
    --from) from=${2:?--from needs a folder}; shift 2 ;;
    --yes-replace-the-shop) yes=yes; shift ;;
    -*) fail "Unknown: $1" ;;
    *) [[ -z $name ]] || fail "One backup at a time."; name=$1; shift ;;
  esac
done
[[ -z $name || $name =~ $SET_NAME ]] || fail "$name is not the name of a backup. See: sudo $0 list"
[[ -z $from ]] || from=$(cd "$from" && pwd)

load_settings
: "${RESTORE_WAIT_SECONDS:=180}"
[[ $RESTORE_WAIT_SECONDS =~ ^[0-9]+$ ]] || fail "RESTORE_WAIT_SECONDS must be a number."
need docker age age-keygen sha256sum flock
[[ -z $BACKUP_REMOTE ]] || need rclone

work=
secrets=
scratch_db=
scratch_media=
key=
image=
live_db=
throw_away() {
  [[ -z $scratch_db ]] || docker rm -f -v "$scratch_db" >/dev/null 2>&1 || true
  [[ -z $scratch_media ]] || docker volume rm -f "$scratch_media" >/dev/null 2>&1 || true
  scratch_db='' scratch_media=''
}
finish() {
  throw_away
  [[ -z $work ]] || rm -rf "$work"
  [[ -z $secrets ]] || rm -rf "$secrets"
}
trap finish EXIT
trap 'say "Failed: $BASH_COMMAND (line $LINENO)" >&2' ERR

# Every backup there is, one line each: its name, a tab, and where it is.
all_sets() {
  local dir set_name
  if [[ -n $from ]]; then
    for dir in "$from"/*/; do
      set_name=$(basename "$dir")
      if [[ $set_name =~ $SET_NAME ]]; then printf '%s\tthe folder %s\n' "$set_name" "$from"; fi
    done
  fi
  for dir in "$BACKUP_DIR"/sets/*/; do
    set_name=$(basename "$dir")
    if [[ $set_name =~ $SET_NAME ]]; then printf '%s\tthis server\n' "$set_name"; fi
  done
  if [[ -n $BACKUP_REMOTE ]]; then
    { rclone lsf --dirs-only "$BACKUP_REMOTE/daily/" 2>/dev/null || true; } | tr -d / | { grep -E "$SET_NAME" || true; } |
      awk '{ print $0 "\taway from the server" }'
    { rclone lsf --dirs-only "$BACKUP_REMOTE/monthly/" 2>/dev/null || true; } | tr -d / | { grep -E "$SET_NAME" || true; } |
      awk '{ print $0 "\taway from the server, as the backup of its month" }'
  fi
  return 0
}

# Puts one file of a backup into the folder $work/NAME, from the first place that has it.
get() {
  local set_name=$1 file=$2 place kind
  for place in ${from:+"$from/$set_name"} "$BACKUP_DIR/sets/$set_name"; do
    if [[ -f $place/$file ]]; then
      ln -sf "$place/$file" "$work/$set_name/$file"
      return 0
    fi
  done
  [[ -n $BACKUP_REMOTE ]] || return 1
  for kind in daily monthly; do
    if rclone copyto --retries 3 "$(remote_set "$kind" "$set_name")/$file" "$work/$set_name/$file" 2>/dev/null; then
      return 0
    fi
  done
  return 1
}

# Puts files of a backup into the folder $work/NAME, the files named or else all of them, and checks that they are as
# they were made.
fetch() {
  local set_name=$1 file
  shift
  mkdir -p "$work/$set_name"
  for file in SHA256SUMS manifest.txt; do
    [[ -e $work/$set_name/$file ]] || get "$set_name" "$file" ||
      fail "The backup $set_name was not found, or is not whole."
  done
  local files=("$@")
  ((${#files[@]})) || mapfile -t files < <(awk '{ print $2 }' "$work/$set_name/SHA256SUMS")
  for file in "${files[@]}"; do
    if ! [[ $file =~ ^[a-z][a-z.-]*$ ]] ||
      ! awk -v f="$file" '$2 == f { found = 1 } END { exit !found }' "$work/$set_name/SHA256SUMS"; then
      fail "The backup $set_name holds no file $file."
    fi
    [[ -e $work/$set_name/$file ]] || get "$set_name" "$file" || fail "The backup $set_name lacks its file $file."
  done
  (cd "$work/$set_name" && sha256sum --check --quiet --ignore-missing SHA256SUMS) ||
    fail "The backup $set_name is damaged: its files are not as they were made."
}

get_key() {
  if [[ -n $key_file ]]; then
    [[ -r $key_file ]] || fail "Cannot read the key in $key_file."
    key=$key_file
  else
    [[ -t 0 ]] || fail "Give the owners' secret key with --key FILE."
    local line
    read -rsp "Paste the owners' secret key (it starts with AGE-SECRET-KEY-) and press Enter: " line
    echo >&2
    line=${line//[[:space:]]/}
    [[ $line == AGE-SECRET-KEY-* ]] || fail "That is not the secret key: it starts with AGE-SECRET-KEY-."
    key=$secrets/key.txt
    printf '%s\n' "$line" >"$key"
  fi
  local public
  public=$(age-keygen -y "$key" 2>/dev/null || true)
  [[ $public == age1* ]] || fail "The key could not be read."
  if [[ -s $BACKUP_RECIPIENTS ]] && ! grep -qF -- "$public" "$BACKUP_RECIPIENTS"; then
    warn "This key is not one of those the new backups are locked with ($BACKUP_RECIPIENTS)."
  fi
}

unlock() {
  age --decrypt --identity "$key" "$1"
}

wait_ready() {
  for _ in $(seq 120); do
    if docker exec "$1" pg_isready -q -h 127.0.0.1 -U "$DB_USER" -d "$DB_NAME" 2>/dev/null; then return 0; fi
    sleep 1
  done
  fail "The database did not start."
}

restore_database() {
  unlock "$work/$2/database.dump.age" |
    docker exec -i "$1" pg_restore --username="$DB_USER" --dbname="$DB_NAME" --exit-on-error --no-owner --no-privileges
}

# Adds the list of the accounts that customers deleted, as the shop had it before the restore ($erased: their numbers
# and when), to that list in the database of the container $1. Fails when that database has no such list.
carry_erased() {
  [[ $(sql_in "$1" "select to_regclass('public.erased_account') is not null") == t ]] || return 1
  {
    printf '%s\n' 'create temp table carried (customer_id bigint, erased_at timestamptz);' \
      'copy carried from stdin with (format csv);'
    cat "$erased"
    printf '%s\n' '\.' 'insert into erased_account (customer_id, erased_at)' \
      '  select customer_id, erased_at from carried on conflict do nothing;'
  } | docker exec -i "$1" psql --username="$DB_USER" --dbname="$DB_NAME" --no-psqlrc --quiet --set=ON_ERROR_STOP=1 \
    --single-transaction --file=- >/dev/null
}

# Puts one archive of photos and films into a volume; with "wipe", the volume is emptied first. tar takes away the
# files that had gone when the archive was made.
unpack() {
  local wipe=
  [[ ${3:-} != wipe ]] || wipe='find /media -mindepth 1 -delete && '
  unlock "$2" | docker run --rm -i --network none -v "$1:/media" "$image" sh -c \
    "${wipe}tar --extract --file=- --listed-incremental=/dev/null --numeric-owner --directory=/media"
}

restore_media() {
  local volume=$1 set_name=$2 base
  if [[ $(fact "$work/$set_name/manifest.txt" media) == changes ]]; then
    base=$(fact "$work/$set_name/manifest.txt" media_base)
    unpack "$volume" "$work/$base/media-full.tar.age" wipe
    unpack "$volume" "$work/$set_name/media-changes.tar.age"
  else
    unpack "$volume" "$work/$set_name/media-full.tar.age" wipe
  fi
  docker run --rm --network none -v "$volume:/media" "$image" chown -R "$MEDIA_OWNER:$MEDIA_OWNER" /media
}

problems=0
ok() { printf '  OK       %s\n' "$*"; }
problem() {
  printf '  PROBLEM  %s\n' "$*"
  problems=$((problems + 1))
}

# A backup, with the copy in full of the photos and films it builds on, fetched, checked and brought back into a
# database and a volume of their own, next to the shop. Says what it finds, and counts the problems.
bring_back_beside() {
  local set_name=$1 manifest base expected restored missing schema_then schema_now count line known lost files
  say "Fetching the backup $set_name..."
  fetch "$set_name"
  manifest=$work/$set_name/manifest.txt
  case $(fact "$manifest" media) in
    full) ;;
    changes)
      base=$(fact "$manifest" media_base)
      [[ $base =~ $SET_NAME ]] || fail "The backup $set_name is damaged: it does not say which backup it builds on."
      say "Fetching the photos and films of the backup $base, which $set_name builds on..."
      fetch "$base" media-full.tar.age
      ;;
    *) fail "The backup $set_name is damaged: its manifest.txt does not say what it holds." ;;
  esac
  ok "found, and unchanged since it was made ($(du -shL "$work" | cut -f1))"
  [[ -n $key ]] || get_key

  say "Bringing it back next to the shop..."
  scratch_db=amazoo-restore-check-$$
  scratch_media=amazoo-restore-check-$$
  docker volume create --label "amazoo.restore-check=$BACKUP_DIR" "$scratch_media" >/dev/null
  docker run -d --name "$scratch_db" --network none --label "amazoo.restore-check=$BACKUP_DIR" \
    -e POSTGRES_USER="$DB_USER" -e POSTGRES_DB="$DB_NAME" -e POSTGRES_PASSWORD="check-$RANDOM$RANDOM" \
    "$image" >/dev/null
  wait_ready "$scratch_db"
  restore_database "$scratch_db" "$set_name" || fail "The database of the backup could not be brought back."
  ok "unlocked with the key"
  restore_media "$scratch_media" "$set_name" || fail "The photos and films of the backup could not be brought back."

  expected=$(fact "$manifest" tables | tr ',' '\n' | sed '/^$/d' | sort)
  restored=$(sql_in "$scratch_db" "select tablename from pg_tables where schemaname = 'public'" | sort)
  missing=$(comm -23 <(printf '%s\n' "$expected") <(printf '%s\n' "$restored") | sed '/^$/d' | paste -sd, -)
  schema_then=$(fact "$manifest" schema)
  schema_now=$(sql_in "$scratch_db" "select version from flyway_schema_history where success and version is not null
    order by installed_rank desc limit 1" 2>/dev/null || true)
  count=$(sed '/^$/d' <<<"$restored" | wc -l)
  if [[ -n $missing ]]; then
    problem "the database came back without the tables $missing"
  elif [[ $schema_then != "$schema_now" ]]; then
    problem "the database came back at version ${schema_now:-?} of its layout, but was at ${schema_then:-?}"
  else
    ok "the database: $((count)) tables, at version ${schema_now:-?} of its layout"
  fi

  # every file of a photo or film that the database knows of must be there, and not empty
  line=$(sql_in "$scratch_db" "select id || '/' || w || case kind when 'photo' then '.webp' else '.mp4' end
      from media, unnest(widths) as w" |
    docker run --rm -i --network none -v "$scratch_media:/media:ro" "$image" sh -c '
      known=0 lost=0
      while read -r p; do
        known=$((known + 1))
        [ -s "/media/$p" ] && continue
        lost=$((lost + 1))
        [ "$lost" -gt 5 ] || echo "           missing: $p" >&2
      done
      echo "$known $lost $(find /media -type f | wc -l)"')
  read -r known lost files <<<"$line"
  if ((lost > 0)); then
    problem "$lost of the $known files of photos and films that the database knows of are not in the backup"
  else
    ok "photos and films: $files files, with all $known that the database knows of"
  fi
  if [[ $files != "$(fact "$manifest" media_files)" ]]; then
    printf '           (when the backup was made there were %s files: some came or went while it was made)\n' \
      "$(fact "$manifest" media_files)"
  fi
}

compare_with_shop() {
  local db=$1 table in_backup in_shop
  local newest="select coalesce(to_char(max(placed_at) at time zone 'Asia/Kolkata', 'YYYY-MM-DD HH24:MI'), '-')
    from orders"
  printf '\n  %-26s %16s %18s\n' "" "in the backup" "in the shop now"
  for table in "${REPORTED_TABLES[@]}"; do
    in_backup=$(rows_in "$scratch_db" "$table")
    in_shop=-
    [[ -z $db ]] || in_shop=$(rows_in "$db" "$table")
    printf '  %-26s %16s %18s\n' "$(reported_name "$table")" "$in_backup" "$in_shop"
  done
  in_backup=$(sql_in "$scratch_db" "$newest" 2>/dev/null || echo -)
  in_shop=-
  [[ -z $db ]] || in_shop=$(sql_in "$db" "$newest" 2>/dev/null || echo -)
  printf '  %-26s %16s %18s\n\n' "newest order (India time)" "$in_backup" "$in_shop"
}

log_practice() {
  printf '%s  %s  %s  %s\n' "$(date '+%Y-%m-%d %H:%M')" "$1" "$2" "$3" >>"$BACKUP_DIR/practice.log"
}

begin() {
  mkdir -p "$BACKUP_DIR/work"
  chmod 700 "$BACKUP_DIR"
  exec 9>"$BACKUP_DIR/.lock"
  flock -n 9 || fail "A backup or a restore runs right now. Try again in a few minutes."
  # what a restore that was stopped hard left behind: none runs now, as this one holds the lock
  docker ps -aq --filter "label=amazoo.restore-check=$BACKUP_DIR" | xargs -r docker rm -f -v >/dev/null
  docker volume ls -q --filter "label=amazoo.restore-check=$BACKUP_DIR" | xargs -r docker volume rm -f >/dev/null
  work=$(mktemp -d "$BACKUP_DIR/work/restore.XXXXXX")
  secrets=$(mktemp -d /dev/shm/amazoo-restore.XXXXXX 2>/dev/null || mktemp -d)
  live_db=$(container_of database)
  if [[ -n $live_db ]]; then
    image=$(docker inspect -f '{{.Image}}' "$live_db")
  else
    image=postgres:18
  fi
}

newest() {
  all_sets | cut -f1 | { grep -v -- '-safety$' || true; } | sort | tail -n 1
}

case $action in
  list)
    rows=$(all_sets)
    [[ -n $rows ]] || { say "No backups were found."; exit 0; }
    printf '%-26s %s\n' BACKUP WHERE
    awk -F'\t' '{ if ($1 in w) w[$1] = w[$1] "; " $2; else w[$1] = $2 } END { for (n in w) printf "%-26s %s\n", n, w[n] }' \
      <<<"$rows" |
      sort
    ;;

  practice)
    begin
    [[ -n $name ]] || name=$(newest)
    [[ -n $name ]] || fail "No backups were found."
    say "Practice restore of the backup $name. The shop goes on as it is."
    bring_back_beside "$name"
    compare_with_shop "$live_db"
    if ((problems == 0)); then
      log_practice practice "$name" OK
      say "The backup $name works: it came back whole. The copy for the practice is thrown away again."
    else
      log_practice practice "$name" PROBLEM
      fail "The backup $name has $problems problem(s): tell whoever looks after the server."
    fi
    ;;

  real)
    [[ -n $name ]] || fail "Say which backup: sudo $0 real NAME. The names: sudo $0 list"
    begin
    db=$(database_container)
    volume=$(media_volume)
    backend=$(container_of backend)
    say "Restore of the backup $name in the place of the shop's database, photos and films."
    bring_back_beside "$name"
    ((problems == 0)) || fail "The backup $name has $problems problem(s), so the shop was left as it is."
    compare_with_shop "$db"
    throw_away
    printf '%s\n' "Everything in the shop now that is not in the backup is lost: orders, accounts, products, photos" \
      "and films that came after it. A safety copy of the shop as it is now is made first, on this server."
    if [[ $yes != yes ]]; then
      [[ -t 0 ]] || fail "Nothing was changed. To go ahead without a question: --yes-replace-the-shop"
      read -rp "Type REPLACE to go ahead: " answer
      [[ $answer == REPLACE ]] || fail "Nothing was changed."
    fi

    # The safety copy of the shop as it is now; none when its database has no tables yet, such as on a new server.
    tables_now=$(sql_in "$db" "select count(*) from pg_tables where schemaname = 'public'") ||
      fail "Could not look into the shop's database, so the shop was left as it is."
    undo="There is no safety copy: the shop's database was empty."
    safety=
    if ((tables_now > 0)); then
      say "The safety copy of the shop as it is now..."
      BACKUP_LOCK_HELD=yes bash "$here/backup.sh" --safety || fail "The safety copy failed, so the shop was left as it is."
      safety=$(cd "$BACKUP_DIR/sets" && printf '%s\n' *-safety | sort | tail -n 1)
      undo="To put the shop back as it was before: sudo $0 real $safety"
    fi
    broken() { fail "$1 The shop's server is stopped. $undo"; }

    if [[ -n $backend ]]; then
      say "Stopping the shop's server..."
      docker stop "$backend" >/dev/null
    fi
    # Accounts that customers deleted stay deleted. The shop's list of them (erased_account: only their numbers) is
    # read now that its server is stopped, and added to the list in the backup, which may be older. The shop's server
    # deletes again, within the hour, any of them that came back with the backup.
    erased=$work/erased-accounts.csv
    : >"$erased"
    if ((tables_now > 0)) &&
      [[ $(sql_in "$db" "select to_regclass('public.erased_account') is not null" 2>/dev/null) == t ]]; then
      sql_in "$db" "copy (select customer_id, erased_at from erased_account) to stdout with (format csv)" >"$erased" ||
        { : >"$erased"; warn "The list of the accounts that customers deleted could not be read: the safety copy has it."; }
    fi
    carried=no
    say "Putting the database of the backup in place..."
    docker exec "$db" psql --username="$DB_USER" --dbname=postgres --no-psqlrc --quiet --set=ON_ERROR_STOP=1 \
      --command="drop database if exists $DB_NAME with (force)" --command="create database $DB_NAME owner $DB_USER" ||
      broken "The shop's database could not be made anew."
    restore_database "$db" "$name" || broken "The database of the backup could not be put in place."
    if [[ -s $erased ]] && carry_erased "$db"; then carried=yes; fi
    say "Putting the photos and films of the backup in place..."
    restore_media "$volume" "$name" || broken "The photos and films of the backup could not be put in place."
    # they are other files now, so the next backup takes them all in full again
    rm -f "$BACKUP_DIR/state/media.snar"

    shop_env=$BACKUP_SHOP_ENV
    [[ -n $shop_env ]] ||
      shop_env="$(docker inspect -f '{{index .Config.Labels "com.docker.compose.project.working_dir"}}' "$db")/.env"
    if [[ -f $work/$name/settings.env.age && -r $shop_env ]]; then
      key_then=$(unlock "$work/$name/settings.env.age" | grep '^SHOP_STAFF_KEY=' || true)
      key_now=$(grep '^SHOP_STAFF_KEY=' "$shop_env" || true)
      if [[ $key_then != "$key_now" ]]; then
        warn "SHOP_STAFF_KEY in $shop_env is not the one of the backup: the staff cannot sign in until it is." \
          "The settings of the backup: sudo $0 settings $name"
      fi
    fi
    if [[ -n $backend ]]; then
      say "Starting the shop's server..."
      docker start "$backend" >/dev/null
      well=no
      for _ in $(seq "$RESTORE_WAIT_SECONDS"); do
        if docker exec "$backend" bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080 &&
          printf "GET /actuator/health HTTP/1.0\r\nHost: localhost\r\n\r\n" >&3 && grep -q "\"UP\"" <&3' 2>/dev/null; then
          well=yes
          break
        fi
        sleep 1
      done
      [[ $well == yes ]] || warn "The shop's server did not say it is well. Look: docker compose logs backend"
      # a backup older than the list: the server makes the list when it starts, and then it can be added
      if [[ -s $erased && $carried == no && $well == yes ]] && carry_erased "$db"; then carried=yes; fi
    else
      say "The shop's server was not running. Start the shop: docker compose up -d"
    fi
    if [[ -s $erased && $carried == yes ]]; then
      say "$(($(wc -l <"$erased"))) account(s) that customers deleted stay deleted: the shop's server deletes again," \
        "within the hour, any that came back with the backup."
    elif [[ -s $erased ]]; then
      warn "The list of the accounts that customers deleted could not be added to the backup, so they may come back." \
        "The list is in the safety copy $safety (the table erased_account): see docs/backups.md."
    fi
    log_practice real "$name" DONE
    say "The shop is back as it was at $name. Open it and look; the backups go on as before."
    ;;

  settings)
    [[ -n $name ]] || fail "Say which backup: sudo $0 settings NAME. The names: sudo $0 list"
    begin
    fetch "$name" settings.env.age
    get_key
    warn "These are the shop's secrets: put them only into the .env file next to compose.yaml."
    unlock "$work/$name/settings.env.age"
    ;;

  *)
    awk 'NR > 1 && /^#/ { sub(/^# ?/, ""); print; next } NR > 1 { exit }' "$0"
    [[ -z $action ]] || exit 1
    ;;
esac
