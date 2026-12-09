#!/bin/sh
# Fetches the small model that reads a search by its meaning, once: each file of meaning-model.txt, checked against its
# size and SHA-256 sum, into FOLDER. On the server it runs in a container of its own just before the shop starts (the
# service "meaning" in compose.yaml), and a file that is there already and right is kept. When a file cannot be fetched,
# the shop starts all the same and its search reads only the words, until the next start tries again. See
# docs/search-by-meaning.md.
#
#   sh meaning.sh LIST FOLDER
set -u
list=$1
folder=$2

# right FILE SIZE SUM: whether the file is there, with that size and that sum
right() {
  [ -f "$1" ] && [ "$(wc -c <"$1" | tr -d ' ')" = "$2" ] && [ "$(sha256sum "$1" | cut -d ' ' -f 1)" = "$3" ]
}

mkdir -p "$folder" || exit 0
grep -v '^#' "$list" | while read -r name sum size from; do
  [ -n "$name" ] || continue
  file=$folder/$name
  right "$file" "$size" "$sum" && continue
  echo "Fetching $name for the search by meaning ($((size / 1000000)) MB)..."
  if curl -fsSL --retry 3 --connect-timeout 30 --max-time 3600 -A model-fetch/1.0 -o "$file.part" "$from" &&
    right "$file.part" "$size" "$sum"; then
    chmod 644 "$file.part"
    mv -f "$file.part" "$file"
  else
    rm -f "$file.part"
    echo "Warning: $name could not be fetched, or is not the file it should be. The search reads only the words until" \
      "the next start." >&2
  fi
done
exit 0
