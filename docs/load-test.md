# The load test

How many shoppers the shop can take at once, and how fast it answers them. A script plays many shoppers at the same
time, each going round the shop as people do, and measures every answer. For whoever looks after the shop's code and
its server.

## In short

- **The script**: `infra/load/load.mjs`. It needs Node 22 or newer, and nothing else.
- **On the laptop**: against a copy of the shop of its own, on the ports 4600 to 4602, with a database of its own. The
  laptop's usual shop (4200, 4201, 4300 and 8080) and its data stay as they are.
- **On the server**: before the shop opens, or at a quiet hour, and without the cart (`--cart no`).
- **Good** means: 95 of 100 answers come within a second, and at most 1 of 100 is wrong. Both can be set.

## What a shopper does

| Step | What is asked | In the shop |
| --- | --- | --- |
| 1 | `/` | The front page, made on the server, as a browser gets it first |
| 2 | `/api/shop/products?department=...` | A department |
| 3 | `/api/shop/products?q=...` | A search, for one of the examples the search box shows |
| 4 | `/api/shop/products/<product>` | A product |
| 5 | `/media/<photo>/<width>.webp` | Its photo, in the size the shop's pages ask for first |
| 6 | `/p/<product>` | The product's page, made on the server |
| 7 | `PUT /api/shop/cart/<choice>` | Into the cart (not with `--cart no`, and not when it is sold out) |
| 8 | `/api/shop/cart` | The cart |

Between two steps the shopper looks for about a second (half a second to one and a half, `--think`). Each shopper keeps
cookies of their own, so they have one cart, as in a browser. After the last step the next visit starts, with another
product, until the time is up. The shoppers come one after the other in the first 30 seconds (`--ramp`), not all in
the same moment.

What it leaves out:

- **The page's own files** (scripts, styles, fonts): a browser keeps them after the first visit.
- **Ordering**: orders would be real orders in the shop, and one network may have only 3 waiting at a time.
- **Signing in**: the codes go by text message, and one network may ask for only a few.

## On the laptop

The copy of the shop uses the laptop's last build: `backend/target/shop-backend-local.jar` and `frontend/dist/shop`.
`start.cmd` makes them, and makes them anew when the code changed. The copy keeps its database and its photos in a
folder of its own (here `amazoo-load`, next to the repository), and fills it with the sample products the first time,
as the laptop's shop does.

From the top folder of the repository, in three windows (PowerShell; on Mac and Linux, `PORT=4600 SHOP_API=... node
...` in one line):

```
cd backend
java -Xmx1g -jar target/shop-backend-local.jar --spring.profiles.active=local --server.port=4601 --shop.local.folder=../../amazoo-load --shop.local.database-port=4602 --shop.media.folder=../../amazoo-load/media
```

```
$env:PORT = '4600'; $env:SHOP_API = 'http://127.0.0.1:4601'
node frontend/dist/shop/server/server.mjs
```

Once the second window says it is listening:

```
node infra/load/load.mjs --site http://127.0.0.1:4600 --api http://127.0.0.1:4601 --shoppers 50 --minutes 3
```

Ctrl+C ends the copy in the first two windows. The folder `amazoo-load` can be thrown away afterwards; the next start
makes it anew.

The laptop's copy is not held back by the shop's limits for one network (it asks from the laptop itself), so it can
play many shoppers with carts. But the laptop is not the server: it also runs the browser, the editor and the script
itself. Its figures show what changes from one version to the next; the server's own figures come from the server.

## On the server

Before the shop opens, both addresses ask for the test password: give it with `--user`. From your own computer, with
the shop's address (the one here is an example):

```
node infra/load/load.mjs --site https://test.shop.example --user tester:password --cart no --shoppers 30 --minutes 3
```

- **`--cart no`**: all the shoppers of the test come from one network, and the shop lets one network make at most 60
  new carts in an hour. More would be refused, and real shoppers on the same network would wait too.
- **When**: while the test runs, the shop is slower for everyone, as in a crowd. Before the shop opens, or at a quiet
  hour, such as early in the morning.
- **From where**: from your own computer the figures include the way through the internet, as for shoppers. From the
  server itself (`ssh`, then the same line with Node installed there) they show the shop alone.

## Reading the result

Every 10 seconds a line shows how many shoppers are there, how many answers came, how many were wrong, and how fast 95
of 100 answers of those 10 seconds came. At the end a table, for each step:

| Column | What |
| --- | --- |
| requests | How many times it was asked |
| wrong | Answers that were not right: an error, a refusal, or none within 30 seconds |
| median | Half the answers came faster than this |
| p95 | 95 of 100 answers came within this: what nearly every shopper sees |
| p99 | 99 of 100 answers came within this |
| slowest | The slowest answer |
| size | The size of an answer, on average |

Then how many requests a second the shop answered, the first wrong answer of each step (to see why), and `Good:` or
`NOT GOOD:`. The script ends with 0 when good, 1 when not, and 2 when it could not start, such as when the shop does not
answer.

When it is not good, the slowest step is the place to look first. The pages made on the server (`page: front` and
`page: product`) ask the shop's server too, so they are slower than the steps they ask for.

## The first run

On 5 December 2026, on the laptop, with its build of that morning and the sample products: 50 shoppers for 3 minutes,
with carts, as in "On the laptop". The laptop ran its usual shop, the editor and other work at the same time.

| Step | requests | wrong | median | p95 | p99 | slowest |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| page: front | 1060 | 0 | 104 ms | 330 ms | 580 ms | 787 ms |
| page: product | 1027 | 0 | 77 ms | 283 ms | 481 ms | 659 ms |
| api: department | 1057 | 0 | 8 ms | 14 ms | 26 ms | 77 ms |
| api: search | 1049 | 0 | 7 ms | 13 ms | 24 ms | 70 ms |
| api: product | 1039 | 0 | 8 ms | 15 ms | 27 ms | 49 ms |
| photo | 1033 | 0 | 4 ms | 7 ms | 11 ms | 24 ms |
| api: into the cart | 845 | 0 | 15 ms | 24 ms | 41 ms | 111 ms |
| api: cart | 841 | 0 | 9 ms | 14 ms | 28 ms | 47 ms |
| **all** | **7951** | **0** | **10 ms** | **152 ms** | **361 ms** | **787 ms** |

About 44 requests a second, none of them wrong: good, by far. 95 of 100 answers came within 152 ms, where a second is
allowed, and in the slowest 10 seconds within 458 ms. The shop's server answers in a few milliseconds; nearly all the
time goes to the pages made on the server, which are the place to look when the shop grows.

## The options

| Option | What it does |
| --- | --- |
| `--site URL` | The shop's address. Needed. |
| `--api URL` | The shop's server, when it is not at the same address: on the laptop, `http://127.0.0.1:4601`. |
| `--shoppers N` | Shoppers at the same time (20). |
| `--minutes M` | How long (2). |
| `--ramp S` | Seconds until all the shoppers are there (30). |
| `--think MS` | How long a shopper looks before the next step, on average (1000). `0`: not at all, as fast as the shop answers. |
| `--cart yes` or `no` | Whether the shoppers put things in a cart (`yes`). |
| `--user NAME:PASSWORD` | The name and password of the private test website. |
| `--p95 MS` | Good when 95 of 100 answers come within this (1000). |
| `--errors PERCENT` | Good when at most this many of 100 answers are wrong (1). |
