#!/usr/bin/env bash
# Tests backup.sh and restore.sh from start to end, on a small shop made for the test only: a database with the
# shop's tables, photos and films, a settings file, and a folder that stands for the place away from the server. All
# of it is thrown away at the end. The shop itself is not touched. See docs/backups.md.
#
#   ./test.sh
#
# It needs docker and what the backups need: age, rclone, flock and the GNU tools. Without them, in a container, from
# the top folder of the repository:
#
#   docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v "$PWD:/repo:ro" docker:cli \
#     sh -c 'apk add -q bash age rclone coreutils findutils flock && bash /repo/infra/server/backup/test.sh'
set -Eeuo pipefail
export LC_ALL=C
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
migrations=$here/../../../backend/src/main/resources/db/migration
image=${TEST_IMAGE:-postgres:18}
owner=10001

for command in docker age age-keygen rclone flock sha256sum; do
  command -v "$command" >/dev/null || { echo "$command is missing." >&2; exit 1; }
done

id=amazoo-backup-test-$(date +%s)-$$
t=$(mktemp -d)
passed=0
dangling_before=$(docker volume ls -q --filter dangling=true | wc -l)

cleanup() {
  local status=$?
  local label
  for label in "amazoo.backup-test=$id" "amazoo.restore-check=$t/backups"; do
    docker ps -aq --filter "label=$label" | xargs -r docker rm -f -v >/dev/null 2>&1 || true
    docker volume ls -q --filter "label=$label" | xargs -r docker volume rm -f >/dev/null 2>&1 || true
  done
  rm -rf "$t"
  if ((status == 0)); then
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
# shellcheck disable=SC2329 # these are called through check
{
  not() { ! "$@"; }
  exists() { compgen -G "$1" >/dev/null; }
  said() { grep -qF -- "$1" "$t/out"; }
  locked() { [[ $(head -c 21 "$1") == age-encryption.org/v1 ]]; }
  no_leftovers() {
    [[ -z $(docker ps -aq --filter "label=amazoo.restore-check=$t/backups") &&
      -z $(docker volume ls -q --filter "label=amazoo.restore-check=$t/backups") ]]
  }
}

# Runs backup.sh or restore.sh on the test's shop. What it says is shown, and kept in $t/out for said.
run() {
  local script=$1 status=0
  shift
  echo "  \$ $script $*"
  BACKUP_SETTINGS=$t/backup.env RESTORE_WAIT_SECONDS=60 bash "$here/$script" "$@" >"$t/out" 2>&1 </dev/null ||
    status=$?
  sed 's/^/        /' "$t/out"
  return "$status"
}

query() {
  docker exec "$id-database" psql --username=shop --dbname=shop --no-psqlrc --quiet --tuples-only --no-align \
    --set=ON_ERROR_STOP=1 --command="$1"
}
in_media() {
  docker run --rm --network none --label "amazoo.backup-test=$id" -v "$id-media:/media" "$image" sh -c "$1"
}
media_files() {
  in_media 'cd /media && find . -type f | LC_ALL=C sort | tr "\n" " "'
}
# A photo or film: its row in the database, and its files, of random bytes.
add_media() {
  local media=$1 kind=$2 ending=webp widths='320 480'
  [[ $kind == photo ]] || ending=mp4 widths='360 720'
  query "insert into media (id, kind, width, height, widths) values ('$media', '$kind', 640, 480,
    '{${widths// /,}}')" >/dev/null
  in_media "mkdir /media/$media && for w in $widths; do head -c 3000 /dev/urandom >/media/$media/\$w.$ending; done &&
    chown -R $owner:$owner /media/$media"
}
remove_media() {
  query "delete from media where id = '$1'" >/dev/null
  in_media "rm -r /media/$1"
}
# What an archive of photos and films holds, one name a line, into $t/listing.
listing() {
  age --decrypt --identity "$t/key.txt" "$1" |
    docker run --rm -i --network none --label "amazoo.backup-test=$id" "$image" tar --list --file=- >"$t/listing"
}
day() {
  date -d "$1 days ago" +%Y-%m-%d_120000
}

p1=00000000-0000-4000-8000-000000000001
p2=00000000-0000-4000-8000-000000000002
p3=00000000-0000-4000-8000-000000000003
p4=00000000-0000-4000-8000-000000000004
v1=00000000-0000-4000-8000-000000000011

echo "Making the shop of the test: $id"
docker volume create --label "amazoo.backup-test=$id" --label "com.docker.compose.project=$id" \
  --label com.docker.compose.volume=media "$id-media" >/dev/null
mkdir -p "$t/shop"
printf 'SHOP_STAFF_KEY=key-one\n' >"$t/shop/.env"
docker run -d --name "$id-database" --network none --label "amazoo.backup-test=$id" \
  --label "com.docker.compose.project=$id" --label com.docker.compose.service=database \
  --label "com.docker.compose.project.working_dir=$t/shop" \
  -e POSTGRES_USER=shop -e POSTGRES_DB=shop -e POSTGRES_PASSWORD=test "$image" >/dev/null
# In the place of the shop's server: one that answers its health check, as the shop's does when it is well.
docker run -d --name "$id-backend" --network none --stop-timeout 1 --label "amazoo.backup-test=$id" \
  --label "com.docker.compose.project=$id" --label com.docker.compose.service=backend \
  -v "$id-media:/media" --entrypoint perl "$image" -MIO::Socket::INET -e '
    $SIG{TERM} = sub { exit 0 };
    my $server = IO::Socket::INET->new(LocalAddr => "127.0.0.1", LocalPort => 8080, Listen => 5, ReuseAddr => 1)
      or die "listen: $!";
    while (my $client = $server->accept) {
      while (my $line = <$client>) { last if $line =~ /^\r?\n$/ }
      print $client "HTTP/1.0 200 OK\r\nContent-Type: application/json\r\n\r\n{\"status\":\"UP\"}\n";
      close $client;
    }' >/dev/null

ready=no
for _ in $(seq 90); do
  if docker exec "$id-database" pg_isready -q -h 127.0.0.1 -U shop -d shop 2>/dev/null; then
    ready=yes
    break
  fi
  sleep 1
done
[[ $ready == yes ]] || { echo "The database of the test did not start." >&2; exit 1; }

# The shop's tables, as Flyway makes them, with Flyway's own table that says how far it got.
mapfile -t scripts < <(find "$migrations" -maxdepth 1 -name 'V*__*.sql' | sort -V)
((${#scripts[@]} > 0)) || { echo "No migrations in $migrations." >&2; exit 1; }
query "create table flyway_schema_history (installed_rank int primary key, version varchar(50),
  description varchar(200) not null, type varchar(20) not null, script varchar(1000) not null, checksum int,
  installed_by varchar(100) not null, installed_on timestamp not null default now(), execution_time int not null,
  success boolean not null)" >/dev/null
rank=0
for script in "${scripts[@]}"; do
  docker exec -i -e "PGOPTIONS=-c client_min_messages=warning" "$id-database" psql --username=shop --dbname=shop \
    --no-psqlrc --quiet --set=ON_ERROR_STOP=1 --single-transaction --file=- <"$script" >/dev/null
  rank=$((rank + 1))
  file=$(basename "$script")
  version=${file#V}
  version=${version%%__*}
  description=${file#*__}
  description=${description%.sql}
  query "insert into flyway_schema_history values ($rank, '$version', '${description//_/ }', 'SQL', '$file', null,
    'shop', now(), 0, true)" >/dev/null
done
echo "  the shop's tables, up to version $version"
# the shop's list of the accounts that customers deleted, made here while the migrations do not make it yet
query "create table if not exists erased_account (customer_id bigint primary key, erased_at timestamptz not null)" \
  >/dev/null
query "insert into erased_account (customer_id, erased_at) values (9001, now() - interval '2 days')" >/dev/null

add_media "$p1" photo
add_media "$p2" photo
add_media "$v1" video
in_media "mkdir /media/new-upload && head -c 3000 /dev/urandom >/media/new-upload/part &&
  chown -R $owner:$owner /media/new-upload"

age-keygen -o "$t/key.txt" 2>/dev/null
: >"$t/recipients.txt"
printf '[offsite]\ntype = local\n' >"$t/rclone.conf"
cat >"$t/backup.env" <<EOF
BACKUP_PROJECT=$id
BACKUP_DIR=$t/backups
BACKUP_RECIPIENTS=$t/recipients.txt
BACKUP_REMOTE=offsite:$t/offsite
BACKUP_FULL_MEDIA_DAY=$(($(date +%u) % 7 + 1))
RCLONE_CONFIG=$t/rclone.conf
EOF

echo "1. Without the owners' key"
check "no backup is made" not run backup.sh
check "and it says why" said "No key to lock the backups with"
age-keygen -y "$t/key.txt" >"$t/recipients.txt"

echo "2. The first backup: everything in full"
check "it works" run backup.sh
set1=$(cat "$t/backups/last-backup")
check "the photos and films are in full" grep -qx media=full "$t/backups/sets/$set1/manifest.txt"
check "it knows the version of the tables" grep -qx "schema=$version" "$t/backups/sets/$set1/manifest.txt"
for file in database.dump.age media-full.tar.age settings.env.age manifest.txt SHA256SUMS; do
  check "$file is away from the server" test -s "$t/offsite/daily/$set1/$file"
done
for file in database.dump.age media-full.tar.age settings.env.age; do
  check "$file is locked" locked "$t/offsite/daily/$set1/$file"
done
check "the settings cannot be read without the key" not grep -q key-one "$t/offsite/daily/$set1/settings.env.age"
check "it is kept as the backup of its month" test -d "$t/offsite/monthly/$set1"
check "the database and the settings stay on this server" test -s "$t/backups/sets/$set1/database.dump.age"
check "the photos and films leave it once they are away" not test -e "$t/backups/sets/$set1/media-full.tar.age"
listing "$t/offsite/daily/$set1/media-full.tar.age"
check "the archive holds the photos" grep -qx "./$p1/480.webp" "$t/listing"
check "and the films" grep -qx "./$v1/720.mp4" "$t/listing"
check "but not the uploads still being made" not grep -q new- "$t/listing"
check "it asks for a practice restore" said "No practice restore in the last month"

echo "3. The next night: what changed"
add_media "$p3" photo
remove_media "$p2"
check "it works" run backup.sh
set2=$(cat "$t/backups/last-backup")
check "it is a backup of its own" test "$set2" != "$set1"
check "of the photos and films that changed" grep -qx media=changes "$t/backups/sets/$set2/manifest.txt"
check "since the first backup" grep -qx "media_base=$set1" "$t/backups/sets/$set2/manifest.txt"
listing "$t/offsite/daily/$set2/media-changes.tar.age"
check "it holds the new photo" grep -qx "./$p3/480.webp" "$t/listing"
check "but not the photos backed up already" not grep -qx "./$p1/480.webp" "$t/listing"
check "it is not the backup of its month" not test -e "$t/offsite/monthly/$set2"

echo "4. A practice restore"
check "it works" run restore.sh practice --key "$t/key.txt"
check "with the newest backup" said "The backup $set2 works"
check "every photo and film is there, and none that went" said "photos and films: 6 files, with all 6 that the database knows of"
check "nothing came or went while the backup was made" not said "some came or went"
check "it is written down" grep -q "practice  $set2  OK" "$t/backups/practice.log"
check "its copy is thrown away" no_leftovers
check "the shop goes on as it was" test "$(query "select count(*) from media")" = 3

echo "5. A damaged backup"
mkdir -p "$t/downloaded"
cp -R "$t/offsite/daily/$set1" "$t/downloaded/"
dd if=/dev/zero of="$t/downloaded/$set1/database.dump.age" bs=1 seek=200 count=16 conv=notrunc 2>/dev/null
check "is not brought back" not run restore.sh practice "$set1" --from "$t/downloaded" --key "$t/key.txt"
check "and it says so" said "The backup $set1 is damaged"

echo "6. The wrong key"
age-keygen -o "$t/wrong-key.txt" 2>/dev/null
check "opens nothing" not run restore.sh practice "$set2" --key "$t/wrong-key.txt"
check "and it says so" said "could not be brought back"
check "and that it is not the key the backups are locked with" said "This key is not one of those"
check "its copy is thrown away" no_leftovers

echo "7. The list of the backups, and the settings in one"
check "the list works" run restore.sh list
check "it has the newest backup" grep -q "^$set2 " "$t/out"
check "and the backup of the month" said "as the backup of its month"
check "each says where it is, one place after the other" \
  said "$(printf '%-26s %s' "$set1" 'this server; away from the server; away')"
check "the settings come out" run restore.sh settings "$set1" --key "$t/key.txt"
check "as they were" grep -qx SHOP_STAFF_KEY=key-one "$t/out"

echo "8. A real restore of the second backup"
add_media "$p4" photo
remove_media "$p1"
printf 'SHOP_STAFF_KEY=key-two\n' >"$t/shop/.env"
# a customer deletes their account after the backup
query "insert into erased_account (customer_id, erased_at) values (9002, now())" >/dev/null
check "without --yes-replace-the-shop and no one to ask, it stops" not run restore.sh real "$set2" --key "$t/key.txt"
check "and it says that nothing was changed" said "Nothing was changed"
check "it works" run restore.sh real "$set2" --key "$t/key.txt" --yes-replace-the-shop
check "the database is as it was" \
  test "$(query "select string_agg(id::text, ' ' order by id) from media")" = "$p1 $p3 $v1"
check "and so are the photos and films" test "$(media_files)" = \
  "./$p1/320.webp ./$p1/480.webp ./$p3/320.webp ./$p3/480.webp ./$v1/360.mp4 ./$v1/720.mp4 "
check "which belong to the shop's server" test -z "$(in_media "find /media ! -user $owner")"
check "the account deleted after the backup stays on the list of deleted accounts" \
  test "$(query "select string_agg(customer_id::text, ' ' order by customer_id) from erased_account")" = "9001 9002"
check "and it says so" said "2 account(s) that customers deleted stay deleted"
check "a safety copy of the shop was made first" exists "$t/backups/sets/*-safety/media-full.tar.age"
check "which stays on this server" not exists "$t/offsite/daily/*-safety"
check "the shop's server runs again" test "$(docker inspect -f '{{.State.Running}}' "$id-backend")" = true
check "and is well" not said "did not say it is well"
check "it warns that the staff's key is another" said "SHOP_STAFF_KEY in $t/shop/.env is not the one of the backup"
check "the next backup takes the photos and films in full" not test -e "$t/backups/state/media.snar"
check "it is written down" grep -q "real  $set2  DONE" "$t/backups/practice.log"
check "its copies are thrown away" no_leftovers

echo "9. The backup after a restore"
check "it works" run backup.sh
set3=$(cat "$t/backups/last-backup")
check "with the photos and films in full" grep -qx media=full "$t/backups/sets/$set3/manifest.txt"
check "it does not ask for a practice restore: there was one" not said "No practice restore"

echo "10. Old backups go"
old=$(day 20)
mkdir -p "$t/backups/sets/$old"
printf 'media=full\n' >"$t/backups/sets/$old/manifest.txt"
touch "$t/backups/sets/$old.sent"
away() {
  mkdir -p "$t/offsite/$1/$2"
  printf 'x\n' >"$t/offsite/$1/$2/media-$3.tar.age"
}
away daily "$(day 45)" full
away daily "$(day 40)" full
away daily "$(day 39)" changes
away daily "$(day 25)" changes
away monthly "$(day 400)" full
away monthly "$(day 300)" full
check "it works" run backup.sh
check "a backup of 20 days ago leaves this server" not test -e "$t/backups/sets/$old"
check "and its mark that it was sent" not test -e "$t/backups/sets/$old.sent"
check "away from the server, one of 45 days ago goes" not test -e "$t/offsite/daily/$(day 45)"
check "and one of changes of 39 days ago" not test -e "$t/offsite/daily/$(day 39)"
check "one of 25 days ago stays" test -d "$t/offsite/daily/$(day 25)"
check "and so does the one in full of 40 days ago that it builds on" test -d "$t/offsite/daily/$(day 40)"
for set in "$set1" "$set2" "$set3"; do
  check "the backup $set stays" test -d "$t/offsite/daily/$set"
done
check "the backup of the month of 400 days ago goes" not test -e "$t/offsite/monthly/$(day 400)"
check "and that of 300 days ago stays" test -d "$t/offsite/monthly/$(day 300)"

echo "11. One at a time"
exec 8>"$t/backups/.lock"
flock -n 8
check "a backup does not start while a restore runs" not run backup.sh
check "and it says why" said "runs right now"
check "a restore does not start while a backup runs" not run restore.sh practice --key "$t/key.txt"
check "and it says why" said "runs right now"
exec 8>&-

echo "12. Nothing left behind"
check "no restore copies" no_leftovers
check "no volumes of finished containers" test "$(docker volume ls -q --filter dangling=true | wc -l)" -le "$dangling_before"
