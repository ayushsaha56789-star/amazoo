# Backups

What the server backs up, where the backups go, how long they are kept, and how a backup is brought back. For the
owners, and for whoever looks after the server.

## In short

- **Every night at 02:30 (India time)** the server backs up the whole shop: the database, the photos and films, and
  the shop's settings.
- **Everything is locked with the owners' key** before it is written. Only the owners' secret key opens a backup. The
  server only has the lock, never the key. If the key is lost, the backups cannot be opened by anyone, so the owners
  keep it in two safe places.
- **The backups go to a place away from the server**: storage at another company. A broken, lost or hacked server
  then does not take the backups with it.
- **Once a month the owners practise a restore.** It brings the newest backup back next to the shop, checks that
  everything is in it, and throws it away again. The shop goes on as it is. A backup that was never tried is only a
  hope.

## What is in a backup

| Part | What it holds |
| --- | --- |
| The database | Every product, price and stock count, every order with its steps, returns and invoices, every customer and staff account, the texts and emails, and the shop's own settings made in the admin. |
| The photos and films | All of them on Sundays. On the other nights only those that came or changed since Sunday, which is much smaller. |
| The shop's settings | The file `.env` next to `compose.yaml`: the passwords of the database, the key that locks the staff's sign-in secrets, and the logins of the text and email services. Without it the staff could not sign in to a shop brought back on a new server. |

Not in a backup: the website's certificates (the door gets new ones by itself), the server's own system and its logs.

## How long backups are kept

| Where | How long |
| --- | --- |
| On the server | 7 days: the database and the settings. The photos and films leave the server's disk once they are safely away. |
| Away from the server | 30 days: the backup of every night. |
| Away from the server, one a month | 12 months: the first backup of each month with all photos and films. |

A night's backup of the photos and films that changed needs the full copy of its Sunday, so that copy is kept as long
as a backup needs it.

## What the owners do once, before the shop opens

1. **Make the key.** On an owner's own computer, never on the server, with the free program
   [age](https://github.com/FiloSottile/age) (for Windows, Mac and Linux):

   ```
   age-keygen -o amazoo-backup-key.txt
   ```

   The file holds the secret key: the line that starts with `AGE-SECRET-KEY-`. Keep the file in two safe places, such
   as a password manager and a USB stick in a locked drawer, and never send it by email or chat. The line
   `# public key: age1...` that the program shows is the lock: whoever looks after the server puts it on the server
   (step 1 of "Setting it up" below). Each owner may have a key of their own; any one of them opens the backups.
2. **Pick the place away from the server.** Storage at a company other than the server's, such as Backblaze B2 or
   Cloudflare R2. Whoever looks after the server logs the server in to it. For a shop with 20 GB of photos and films
   it holds about 350 GB after a year; see the place's own page for what that costs.
3. **Hear when a backup did not come.** A free check at [healthchecks.io](https://healthchecks.io): every backup tells
   it that it finished, and when one night's does not, it emails the owners. Make a check with a period of 1 day and
   a grace time of 3 hours, and give its address to whoever looks after the server.
4. **Put a reminder in the calendar** for a practice restore on the first of each month.
5. **Try it once on a new server**, before the shop opens: the steps of "A new server from a backup", with the newest
   backup, on a small server rented for an hour. Then everyone knows the key, the place and the steps work.

## The practice restore, once a month

About ten minutes. On the server:

```
sudo /srv/amazoo/infra/server/backup/restore.sh practice
```

It asks for the secret key: paste the line that starts with `AGE-SECRET-KEY-` and press Enter. It is not shown, and
it is forgotten when the practice ends. The practice then:

- fetches the newest backup, from the server or from the place away from it, and checks that no file of it changed
  since it was made;
- unlocks it, and brings the database and the photos and films back into a copy of their own, next to the shop;
- checks that every table is there, and every photo and film that the database knows of;
- shows how many products, orders, customer accounts, photos and films and staff accounts the backup holds, next to
  the shop now, and the newest order in each;
- throws the copy away.

Good: `The backup 2026-12-05_023012 works`. Anything else, such as a line with `PROBLEM`: tell whoever looks after the
server. Each practice is written down in `/var/backups/amazoo/practice.log`, and the nightly backup reminds in its log
when there was none for a month.

## Bringing the shop back

A restore puts a backup in the place of the shop's database and its photos and films. **Everything that came after
the backup is lost**: orders, accounts, products, photos and films. When only a few things went wrong, such as a
product deleted by mistake, putting them right by hand is often better.

1. See which backups there are. Their names are the date and time they were made:

   ```
   sudo /srv/amazoo/infra/server/backup/restore.sh list
   ```

2. Bring one back:

   ```
   sudo /srv/amazoo/infra/server/backup/restore.sh real 2026-12-05_023012
   ```

   It first checks the backup as a practice does, and shows the backup next to the shop as it is now. Nothing changes
   until `REPLACE` is typed. Then it makes a safety copy of the shop as it is (it stays on the server), stops the
   shop's server, puts the database and the photos and films of the backup in place, and starts the server again. The
   shop is away for a few minutes.

   Accounts that customers deleted stay deleted: the restore adds the shop's list of them (only their numbers) to the
   backup, and within the hour the shop's server deletes again any that came back with it.
3. If anything goes wrong, the last lines say how to put the shop back as it was before: with the safety copy, such
   as `restore.sh real 2026-12-06_101500-safety`.
4. Open the shop and look: a few products, the newest orders. The orders that came after the backup are not there.
   The table that the restore showed has the newest order of each.

## A new server from a backup

When the server is lost. Whoever looks after the server:

1. Sets up the new server as in [new-server.md](new-server.md), with the shop's code in `/srv/amazoo`, but does not
   start the shop yet.
2. Sets the backups up (see "Setting it up" below): `install.sh`, the owners' public key, the login of the place away
   from the server, and `BACKUP_REMOTE`. Then `restore.sh list` shows the backups that are there.
3. Brings the shop's settings back (an owner pastes the key):

   ```
   cd /srv/amazoo/infra/server
   sudo backup/restore.sh settings 2026-12-05_023012 | sudo tee .env >/dev/null
   sudo chmod 600 .env
   ```

4. Starts the database and the shop's server only, without the door, so that no one visits an empty shop:

   ```
   sudo docker compose up -d database backend
   ```

5. Brings the backup back, and then starts the rest:

   ```
   sudo backup/restore.sh real 2026-12-05_023012
   sudo docker compose up -d
   ```

6. Points the shop's domain to the new server, and makes the first backup of the new server:
   `sudo systemctl start amazoo-backup.service`.

One limit: the lost server's list of the accounts that customers deleted is lost with it, so an account deleted after
the backup was made comes back with the backup.

## Setting it up

For whoever looks after the server. The server needs `docker`, `age`, `rclone` and `curl`; on Ubuntu
`sudo apt install age rclone curl`. [new-server.md](new-server.md) puts them on a new server.

```
sudo /srv/amazoo/infra/server/backup/install.sh
```

It makes the settings `/etc/amazoo/backup.env` (only root can read them), the folder `/var/backups/amazoo`, and the
timer that starts the backup every night. It can be run again; settings already there are kept. It ends with what is
still to do:

1. The owners' public key, one line `age1...` each:
   `echo 'age1...' | sudo tee -a /etc/amazoo/backup-recipients.txt`
2. The place away from the server: `sudo rclone config --config /etc/amazoo/rclone.conf` makes its login (for
   example a remote named `b2`), and `BACKUP_REMOTE=b2:amazoo-backups` in `/etc/amazoo/backup.env` says where.
3. `BACKUP_PING_URL` in `/etc/amazoo/backup.env`: the address of the check at healthchecks.io.
4. The first backup now, and what it said:

   ```
   sudo systemctl start amazoo-backup.service
   journalctl -u amazoo-backup -n 100
   ```

5. A practice restore: `sudo /srv/amazoo/infra/server/backup/restore.sh practice`.

The other settings, with what each does, are in `backup.env.example`: how long backups are kept, the day of the full
copy of the photos and films, and the folders.

### A safer place away from the server

Whoever breaks into the server can use its login to the place away from it. With a login that may only add files,
they cannot delete the backups:

- At Backblaze B2: an application key for the one bucket with only `listFiles`, `readFiles` and `writeFiles`, and
  lifecycle rules on the bucket that remove the files of `daily/` after 37 days and of `monthly/` after 380 days. In
  `daily/` the extra week keeps each Sunday's full copy as long as the nights that build on it. In `monthly/` each
  backup is whole by itself: 380 days is a little more than the server's own 12 × 31 = 372 days, so one a month is
  kept for a year, and none stays as long as 13 months.
- `BACKUP_PRUNE_REMOTE=no` in `/etc/amazoo/backup.env`, so that the backup does not try to delete old backups there
  itself.

## How it works

The scripts are in [infra/server/backup](../infra/server/backup):

| File | What it does |
| --- | --- |
| `backup.sh` | The nightly backup. `--full` takes all photos and films; `--safety` makes a full copy that stays on the server (the restore uses it). |
| `restore.sh` | `list`, `practice [NAME]`, `real NAME` and `settings NAME`. `--key FILE` reads the key from a file; `--from FOLDER` takes backups from a folder, such as backups downloaded by hand. |
| `lib.sh` | What both share: the settings, the names, how the shop's containers are found. |
| `install.sh` | The settings, the folder and the timer. |
| `amazoo-backup.service`, `amazoo-backup.timer` | The nightly start by systemd, at 02:30 India time, a few minutes later at random, and at once after the server was off then. |
| `test.sh` | The test of it all; see below. |

A backup is a folder named after the time it was made, such as `/var/backups/amazoo/sets/2026-12-05_023012/`:

| File | What it is |
| --- | --- |
| `database.dump.age` | `pg_dump --format=custom` of the database. Before it is locked, `pg_restore --list` reads it back. |
| `media-full.tar.age` or `media-changes.tar.age` | The volume of photos and films, by GNU tar with `--listed-incremental`: in full, or what changed since the last copy in full (each night against the full copy, not against the night before). Folders of uploads still being made (`new-*`) are left out. |
| `settings.env.age` | The shop's `.env`. |
| `manifest.txt` | When, the version of PostgreSQL and of the tables (Flyway), the tables, what kind of copy of the photos and films and which full copy it builds on, and how many files and bytes they were. |
| `SHA256SUMS` | The checksums of all the files above. Every restore checks them first. |

- **Locked with [age](https://age-encryption.org)**, for the public keys in `/etc/amazoo/backup-recipients.txt`. The
  secret key is never on the server. A pasted key is kept in `/dev/shm` while the restore runs and removed after it.
- **The database first, then the photos and films.** The shop writes a file before the row that names it, so every
  file named in the database copy is in the copy of the photos and films made after it. Files that came in between
  are only extra. tar runs in a container of the database's image, which is on the server already.
- **Away from the server** with `rclone copy` to `BACKUP_REMOTE/daily/NAME/`, then `rclone check` that every file
  arrived whole. Only then is the backup marked `NAME.sent`, and its photos and films leave the server's disk. A
  backup that could not be sent is sent the next night. The first backup of a month with the photos and films in full
  is also copied to `BACKUP_REMOTE/monthly/NAME/`.
- **Old backups**: on the server after `BACKUP_KEEP_LOCAL_DAYS`, away from it after `BACKUP_KEEP_REMOTE_DAYS`, keeping
  the full copy each kept backup builds on (the newest in full at or before it), and those of the months after
  `BACKUP_KEEP_MONTHS` months.
- **One at a time**: backup and restore take the lock `/var/backups/amazoo/.lock`, so they never run at once.
- **The check at healthchecks.io**: `BACKUP_PING_URL/start` when a backup starts, `BACKUP_PING_URL` when it is done,
  `BACKUP_PING_URL/fail` when it fails.
- **A practice restore** fetches a backup (from `--from FOLDER`, from the server, or from away), checks the checksums,
  and brings it back into a database container (the image of the shop's database, without network) and a volume of
  its own. It checks that the tables of `manifest.txt` are there, at the same version of Flyway, and that every file
  of a photo or film that the database names is there and not empty. It writes the result into `practice.log`, and
  removes the container and the volume. Ones left behind by a restore that was stopped hard are removed by the next.
- **A real restore** does the same, then asks, makes the safety copy (`backup.sh --safety`), stops the shop's server,
  reads the list of the accounts that customers deleted (the table `erased_account`, when there is one), drops and
  makes the database anew, restores it with `pg_restore`, adds that list to the restored one (`on conflict do
  nothing`; for a backup older than the table, once the shop's server has made it), empties the volume and unpacks
  the photos and films (tar takes away the files that had gone), gives them to the user of the shop's server (10001),
  and starts the server again until `/actuator/health` says `UP`. The next backup then takes the photos and films in
  full. When the backup's `SHOP_STAFF_KEY` is not the one in the shop's `.env`, it says so: the staff cannot sign in
  until it is.

## The test

[infra/server/backup/test.sh](../infra/server/backup/test.sh) tries all of the above on a small shop of its own: a
database with the shop's tables made by its migrations, photos and films, a settings file, and a folder in the place
of the storage away from the server. It checks a backup without a key, the first backup, the next night's, a practice
restore, a damaged backup, the wrong key, the list and the settings, a real restore (an account deleted after the
backup stays deleted), the backup after it, the removal
of old backups, and that a backup and a restore never run at once. It throws everything away at the end, and does not
touch the shop. About three minutes.

On a computer with docker, age, rclone and flock: `infra/server/backup/test.sh`. Or in a container, from the top
folder of the repository:

```
docker run --rm -v /var/run/docker.sock:/var/run/docker.sock -v "$PWD:/repo:ro" docker:cli \
  sh -c 'apk add -q bash age rclone coreutils findutils flock && bash /repo/infra/server/backup/test.sh'
```

## When something goes wrong

| It says | What to do |
| --- | --- |
| `No key to lock the backups with` | The owners' public key is not in `/etc/amazoo/backup-recipients.txt` yet: see "Setting it up". |
| `No place away from the server is set` | `BACKUP_REMOTE` is empty: the backups are on the server only. |
| `Not enough room on the disk for the backup` | Make room (old Docker images: `docker image prune`), or move the shop to a larger disk. |
| `Another backup or restore runs right now` | Wait for it: `systemctl status amazoo-backup`. |
| healthchecks.io emails that a backup did not come | `journalctl -u amazoo-backup -n 200` shows why. |
| `The backup ... is damaged` | Its files are not as they were made. Take an older backup, and look at the place away from the server. |
| `This key is not one of those the new backups are locked with` | The key pasted is another than the one on the server. An old backup may still have an old key. |
| `SHOP_STAFF_KEY ... is not the one of the backup` | After a restore: put the line `SHOP_STAFF_KEY=` from `restore.sh settings NAME` into the shop's `.env`, then `docker compose up -d`. |
| `The list of the accounts that customers deleted could not be added` | After a restore: whoever looks after the server copies the rows of the table `erased_account` of the safety copy it names into the shop's database (`insert ... on conflict do nothing`). The shop's server then deletes those accounts again within the hour. |
