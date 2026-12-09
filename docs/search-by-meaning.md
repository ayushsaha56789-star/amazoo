# Search by meaning

The shop's search reads the words a shopper types, and fixes small spelling mistakes. Search by meaning adds one thing:
when the words alone find nothing, or have to leave some words out, a small model reads what the whole search means, and
shows the products that come closest to it. In the sample shop, "something to drink tea in" finds the chai mug,
although no product says "drink tea in". It reads Hindi, English and Hinglish alike: "पानी की बोतल" finds the steel
bottle, and "chai ka cup" the chai mug.

The search stays as it was whenever the words find what was asked for. The meaning only helps when they do not.

When the shop sells nothing of the kind, it may show what comes nearest: in the sample shop, "laptop" shows the backpack
and the reading lamp, and "mobile phone" the headphones. "Sofa" and "television" show nothing, as nothing comes near
enough.

## What shoppers see

- Above the products: **These come closest to what you mean.**
- No "We read ... as ..." and no "Keep my spelling" then, as the words did not decide what is shown.
- Everything else is as in any search: the filters, the sorting, the prices and the delivery day for their PIN code.

On the admin website, the page **Search** says it too: "The words alone do not find it all. By what the whole search
means, it shows 3 products."

## The model

| | |
| --- | --- |
| Name | multilingual-e5-small, made by intfloat |
| Licence | MIT: free, also for a shop, and nothing to pay |
| Where it comes from | huggingface.co, at one fixed version |
| Files | `model.safetensors`, 471 MB, and `tokenizer.json`, 17 MB |
| Checked | Each file against its size and its SHA-256 sum, in `backend/src/main/resources/app/shop/search/meaning-model.txt` |

The model is **never part of the code** on GitHub: it is fetched once, on each computer. It is worked out by the
server's own processor, in plain Java, so nothing else has to be installed, and it runs the same on Windows, on Linux,
and on the server's ARM processor.

**While the shop runs, it asks nobody anything.** What shoppers search for never leaves the server.

## On a laptop

`start.cmd` (or `node infra/local/start.mjs`) fetches the model the first time, into `.local/meaning`, about 490 MB. It
says how far it is. Later starts see the files are there, and fetch nothing.

- `--no-meaning`: start without it. The search reads only the words.
- The browser tests start the shop with `--no-meaning`, so that they find the same products on every computer.
- The backend's own tests use a small made-up model of their own, so they never need the real one. The real model is
  only tried by `ModelSenseTests`, and only when `.local/meaning` is there.

## On the server

`infra/server/compose.yaml` has a small service **meaning**. Each time the shop starts, it runs
`infra/server/meaning.sh`, which fetches the model into the Docker volume `meaning` when it is not there yet, checks it,
and stops. The first start takes a few minutes longer; later starts fetch nothing.

- The backups leave the model out: it is not the shop's data, and the next start fetches it again.
- A new server, or a lost volume: nothing to do, the next start fetches it.

## When it is off

The shop never waits for the model, and never fails because of it. Without it, the search reads only the words, as
before. The server's log says which:

| The log says | What it means | What to do |
| --- | --- | --- |
| Search by meaning is on, with the model in ..., read in 2600 ms | All is well | Nothing |
| Search by meaning is off, as shop.meaning.folder is not set | Started on purpose without it, such as with `--no-meaning` | Nothing, or start without `--no-meaning` |
| Search by meaning is off, as ... is not there | The model was never fetched | Start again with the internet on |
| Search by meaning is off, ... cannot be used: ... is not the file it should be | A file is broken, or the fetch stopped halfway | Laptop: delete the folder `.local/meaning` and start again. Server: in `/srv/amazoo/infra/server`, `sudo docker compose down`, `sudo docker volume rm shop_meaning`, then `sudo docker compose up -d` |
| Warning: model.safetensors could not be fetched | The server could not reach huggingface.co | Nothing: the next start tries again |
| Search by meaning failed, so the search reads only the words for now | The model went wrong during a search | Said at most once an hour. If it stays, send the log to whoever looks after the server |

## How fast, and how much memory

Measured on a laptop with the sample shop:

| | |
| --- | --- |
| Reading the model at the start, with its check | about 2.6 seconds, after the shop is already open |
| Reading the texts of the products | about 0.4 seconds a product, in the background, one at a time; 12 products took 5.3 seconds |
| One search by meaning | 26 to 41 thousandths of a second |
| Memory | about 110 MB of the server's Java memory, and the 384 MB word table, which the system reads from the disk as needed |

With a thousand products, reading them all after a start takes about 7 minutes. Until then, a search uses the products
read so far, and those it can read at once (at most 0.3 seconds of each search). The texts of products are kept in
memory only, and read again after every start.

At most two searches use the model at the same time; a third one, at that moment, reads only the words.

## Which products come close enough

Every product comes somewhat close to every search, so the shop asks for more than that. A product is shown when:

1. it comes closer than the product in the middle of the whole shop, by at least **0.04**, and
2. it comes at most **0.04** less close than the closest product.

These two numbers were found with the sample shop, in Hindi, English and Hinglish. **With the real catalogue they
should be tried again**: with many more products, the middle moves. They are in `ModelSense.java`, at `BAR`.
