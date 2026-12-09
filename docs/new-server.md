# A new server

What the shop's server needs, how to rent one, and how to set it up with one script. For whoever looks after the
server, and for the owners, who pick the server and pay for it.

## In short

- **Rent a virtual server of its own** in India: Ubuntu 24.04 LTS, 4 GB of memory, 2 CPUs, 80 GB of disk, with an
  IPv4 and an IPv6 address.
- **One script sets it up**: `setup-vps.sh`. It makes a user who signs in with a key only, closes the server to
  everything but SSH and the shop, turns the daily security updates on, and puts Docker, the shop's code and its
  settings file on the server. It can be run again at any time.
- **Then**: fill in the settings, point the shop's two addresses at the server, start the shop, and set the backups up
  ([backups.md](backups.md)) the same day.

Until the shop opens, both addresses are the private test website: they ask for the test password.

## What to rent

| | What | Why |
| --- | --- | --- |
| Kind | A virtual server of its own (KVM), not a "container" (OpenVZ, LXC) or a web hosting plan | Docker needs a server of its own |
| System | Ubuntu 24.04 LTS (Debian 12 works too) | The script is made for it; it gets updates until 2029 |
| Memory | 4 GB. 2 GB works, with the swap the script makes, but building the shop is then slow | The database, the shop's server and website, and building them |
| CPUs | 2 | Building the shop, and many shoppers at once |
| Disk | 80 GB (SSD) | The photos and films, the database, 7 days of backups, and Docker's images |
| Where | In India, such as Mumbai, Bangalore, Chennai or Delhi | The shoppers are in India: the pages come faster |
| Addresses | One IPv4 and IPv6 | Many phones in India reach the internet over IPv6 |

Some companies with servers in India: DigitalOcean (Bangalore), Vultr (Mumbai, Bangalore, Delhi), Akamai / Linode
(Mumbai, Chennai) and AWS Lightsail (Mumbai). The owners pick one; prices change, so see their pages.

When ordering:

- the system: **Ubuntu 24.04 LTS**;
- **IPv6 on**: with some companies it is a box to tick;
- **your SSH key** (see the next part), if the page asks for one. The company then puts it on the server, and the
  script takes it from there. If the company only gives a password for root, the script needs the key with `--key`.

## Your SSH key

The server lets people in with a key only, not with a password. Each person who looks after the server has a key of
their own. On your own computer, once (Windows: in PowerShell; Mac and Linux: in the Terminal):

```
ssh-keygen -t ed25519
```

Give it a passphrase when it asks. It makes two files in the folder `.ssh` in your home folder:

- `id_ed25519`: the secret part. It never leaves your computer: not to a server, not by email or chat.
- `id_ed25519.pub`: the public part, one line `ssh-ed25519 AAAA... name`. This one goes to the server. It is not a
  secret.

## Setting the server up

1. Sign in with the address on the company's page, as root or as the first user the company made (such as `ubuntu`
   on Lightsail). The addresses here are examples:

   ```
   ssh root@203.0.113.10
   ```

2. Fetch the shop's code and run the script, with the line of your `id_ed25519.pub`:

   ```
   sudo apt-get update && sudo apt-get install -y git
   sudo git clone https://github.com/ayushsaha56789-star/amazoo.git /srv/amazoo
   sudo bash /srv/amazoo/infra/server/setup-vps.sh --user amazoo --key 'ssh-ed25519 AAAA... name'
   ```

   It takes 5 to 10 minutes. It shows each step, then its checks, then what is still to do. `--key` may be left out
   when the company already put your key on the server: the keys of root, and of the user who used `sudo`, are added
   too.

3. **Before closing the window**: open a new one on your own computer, and there:

   ```
   ssh amazoo@203.0.113.10
   sudo true
   ```

   `sudo true` must say nothing. Only then close the first window: root cannot sign in any more, and no one can sign
   in with a password.

4. If the script says so, restart the server once: `sudo reboot`, and sign in again after a minute.

| Option | What it does |
| --- | --- |
| `--user NAME` | The user to sign in with: `amazoo`. A user who is there already is kept as they are. |
| `--key KEY` | A public key for that user: its line, or a file with such lines. It can be given more than once. |
| `--swap SIZE` | Swap on the disk, when the server has none: `2G`, or `0` for none. |
| `--check` | Only shows the checks, and changes nothing. |

When the script is run again, what is there already stays: the user, the keys (new ones are added), the shop's code
and its settings file.

## What it does

| Part | What it does |
| --- | --- |
| Updates | Brings the system up to date, and puts on what the shop needs: Docker's own packages (version 27 or newer, with Compose), git, the firewall `ufw`, `fail2ban`, and `age` and `rclone` for the backups. |
| The user | `amazoo`, who signs in with a key only. They have no password, so `sudo` asks for none. |
| SSH | With a key only. Root cannot sign in, and no one with a password: `/etc/ssh/sshd_config.d/10-amazoo.conf`. |
| Firewall | Lets in SSH (a few new connections at a time from one address) and the shop: 80 and 443, and 443 over UDP for HTTP/3. Nothing else, for IPv4 and IPv6. A server whose system cannot count connections lets SSH in without that limit, and the script says so: it never turns the firewall on without SSH. |
| fail2ban | An address that fails to sign in 5 times in 10 minutes waits an hour. |
| Security updates | Every day, by themselves. When one needs a restart, such as a new kernel, the server restarts at 04:30 India time, and the shop comes back by itself. |
| Time | India's time (Asia/Kolkata), kept right by the internet. The backups run at 02:30 of it. |
| Logs | The system's logs take at most 1 GB, and are kept for a month. |
| Swap | 2 GB on the disk, used only when memory runs short. |
| IPv6 | Keeps the server's IPv6 working once Docker forwards IPv6 (see "IPv6" below). |
| The code | The shop's code in `/srv/amazoo`, from GitHub. |
| The settings | `/srv/amazoo/infra/server/.env`, which only root can read, with a new password for the database and a new `SHOP_STAFF_KEY`. |

## Moving, or a lost server

When the shop's data comes from a backup: set the server up as above, then stop, and go on with "A new server from a
backup" in [backups.md](backups.md). **Do not start the shop before its settings are back from the backup**: the
database keeps the password of its first start, and the backup's settings have another.

## The settings

```
sudo nano /srv/amazoo/infra/server/.env
```

What each line is for is written above it. Ctrl+O and Enter save, Ctrl+X closes. For the first start:

| Setting | What |
| --- | --- |
| `SHOP_ADDRESS` | The shop's address, such as `test.shop.example`. |
| `ADMIN_ADDRESS` | The admin's address, such as `test-admin.shop.example`. |
| `SHOP_DB_PASSWORD` | Made by the script. Never change it once the shop has started: the database keeps the first one. |
| `SHOP_STAFF_KEY` | Made by the script. Without it every member of the staff has to set up the phone app again. The backups keep it; the owners keep a copy too. |
| `TEST_USER`, `TEST_PASSWORD_HASH` | The name and password of the private test website. The hash comes from `sudo docker run --rm -it caddy:2-alpine caddy hash-password`; write every `$` in it twice (`$$`). |
| Texts and emails | The lines that start with `SHOP_SMS_` and `SHOP_MAIL_`: see [texts-and-emails.md](texts-and-emails.md). |

Never put the filled-in file into git, or send it by email or chat.

## The shop's addresses

At the company where the domain was bought, four records: an `A` record with the server's IPv4 address and an `AAAA`
record with its IPv6 address, for each of the two addresses. The script's last lines show both. With the examples:

| Name | Type | Value |
| --- | --- | --- |
| `test.shop.example` | A | `203.0.113.10` |
| `test.shop.example` | AAAA | `2001:db8::10` |
| `test-admin.shop.example` | A | `203.0.113.10` |
| `test-admin.shop.example` | AAAA | `2001:db8::10` |

If the script says that its IPv4 address is "inside the provider's network", the public one is on the company's page.

Some companies also have a firewall of their own in front of the server, such as AWS Lightsail ("Networking") or a
DigitalOcean "Cloud Firewall". Open the same ports there: 22, 80 and 443 over TCP, and 443 over UDP, for IPv4 and IPv6.

## Starting the shop

```
cd /srv/amazoo/infra/server
sudo docker compose up -d --build
```

The first start takes 10 to 20 minutes: it builds the shop's server and website. `sudo docker compose ps` then shows
the four parts running: `database`, `backend`, `website` and `door`. The door gets the certificates for both addresses
by itself, once the addresses point at the server. Open the shop's address in a browser: it asks for the test
password.

The first start also fetches the small model of the search by meaning, about 490 MB, with a fifth part, `meaning`,
which stops when that is done. Without it the shop starts all the same: see
[search-by-meaning.md](search-by-meaning.md).

A new shop delivers nowhere until an owner says where: on the admin website, under **Where we deliver**, press
"Deliver to all of India", or add the places one by one.

## Checks

After the first start, and whenever something seems wrong:

```
sudo bash /srv/amazoo/infra/server/setup-vps.sh --check
```

Each line starts with `ok` or `NO`, and the last one says `All is well.` or how many things to look at. A `NO` line
says what is wrong, and where to look.

Before the shop opens, a load test shows how fast the server answers many shoppers at once: "On the server" in
[load-test.md](load-test.md).

## IPv6

Many phones in India reach the shop over IPv6. Two things must work.

**The server has an IPv6 address.** `--check` shows it under "Addresses". If not, turn IPv6 on at the company's page
(often a setting of the server, or "Networking"), and restart the server.

**The door sees each shopper's own address.** The shop holds back too many codes, carts or searches from one network.
For that the door must see where each shopper comes from, and not one address of Docker's for everyone. The shop's
network inside Docker therefore has IPv6 addresses of its own. Two checks, on the server:

```
cd /srv/amazoo/infra/server
sudo docker compose exec door ip -6 addr
```

It must show an address that starts with `fd`. If not: `sudo docker compose down` and `sudo docker compose up -d`.
That makes the network anew; the data stays.

Then open the shop on a phone with mobile data, not Wi-Fi, and right after that, on the server:

```
sudo docker compose exec door netstat -tn | grep ':443 '
```

Good: the phone's own address, such as `2409:...` or `2401:...`, or a public IPv4 address such as `49.x.x.x` or
`106.x.x.x`. Wrong: `172.x.0.1` or `fd...::1`. Then all shoppers look like one, and the limits would hold them back
together: do not open the shop like that.

Only the door may have ports open on the server (80 and 443 in `compose.yaml`). The firewall does not guard ports that
Docker opens, so no other part may have any.

## The backups

The same day the shop starts: "Setting it up" in [backups.md](backups.md).

```
sudo /srv/amazoo/infra/server/backup/install.sh
```

## A new version of the shop

A backup first, then the new version:

```
sudo systemctl start amazoo-backup.service
cd /srv/amazoo
sudo git pull
cd infra/server
sudo docker compose up -d --build
```

The first line waits until the backup is done. While the new version is built, the shop stays open; when it starts,
the shop is away for about a minute.

## Signing in, and keys

- **Sign in**: `ssh amazoo@203.0.113.10`, and `sudo` before each command that changes something.
- **Let a person in**: they send the line of their `id_ed25519.pub` (it is not a secret), and on the server:

  ```
  echo 'ssh-ed25519 AAAA... name' | sudo tee -a /home/amazoo/.ssh/authorized_keys
  ```

- **Let a person out**, such as when they stop looking after the server or lose their computer: delete the line of
  their key in `sudo nano /home/amazoo/.ssh/authorized_keys`, and save.

## When something goes wrong

| What | What to do |
| --- | --- |
| `Permission denied (publickey)` | The server does not know the key of this computer. Sign in from a computer it knows, and let this one in (see above). If no one can sign in any more: the company's page has a console and a way to set a new password for root; sign in there and add a key to `/home/amazoo/.ssh/authorized_keys`. |
| `Connection timed out` or `Connection refused` when signing in | The company's own firewall, or a wrong address. Or fail2ban: an address that failed to sign in 5 times waits an hour. Wait, or sign in from another network. |
| The script says `Stopped:` | It stopped before changing more; the line says why. Put that right, and run it again. |
| The script says `Failed:` | A command failed; the lines above it say why, often the internet or a package server that was away for a moment. Run it again. |
| `docker compose` says a variable "is missing a value" | That setting is empty in `.env`. |
| The shop's address shows nothing, or a warning about its certificate | The addresses do not point at the server yet: `nslookup test.shop.example` on your computer shows where they point. A change takes a few minutes, sometimes hours. Then `sudo docker compose logs door`. |
| The disk is almost full | `df -h` shows it. Old builds take room: `sudo docker image prune` and `sudo docker builder prune`. |
| `--check` says `NO` | The line says what is wrong, and where to look. |

What the server notices by itself, and how the owners hear of it: [when-something-breaks.md](when-something-breaks.md).
