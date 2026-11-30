#!/usr/bin/env python3
"""
Builds the Azerbaijani word list (az.trie) and next-word table (az.bigrams).

FrequencyWords and OpenSubtitles - the sources build_dict.py and build_bigrams.py read for
every other language - have no Azerbaijani, so this takes its text from the Leipzig Corpora
Collection (https://wortschatz.uni-leipzig.de, CC BY 4.0): Azerbaijani Wikipedia and news.
The corpora are turned into the same shapes the two builders already read - a
"word count" frequency list and a gzipped file of lines - and handed to them unchanged.

There is no Hunspell dictionary for Azerbaijani, so the list stands on frequency alone, at
build_dict's MIN_COUNT_NO_WORDLIST floor.

usage: build_az.py <output dir>
"""
import collections
import gzip
import os
import pathlib
import re
import sys
import tarfile
import tempfile
import urllib.request

import build_dict
import build_bigrams

CORPORA = [
    "https://downloads.wortschatz-leipzig.de/corpora/aze_wikipedia_2021_300K.tar.gz",
    "https://downloads.wortschatz-leipzig.de/corpora/aze_newscrawl_2013_300K.tar.gz",
]

LATIN = "abcdefghijklmnopqrstuvwxyz"
ALPHABET = set(LATIN + "çəğıöşü")


def az_lower(text):
    """Lowercase with Turkic dotted/dotless i: I -> ı, İ -> i."""
    return text.replace("I", "ı").replace("İ", "i").lower()


def fetch(url, work):
    name = url.rsplit("/", 1)[1]
    archive = work / name
    if not archive.exists():
        sys.stderr.write("fetching %s\n" % url)
        with urllib.request.urlopen(url) as response, open(archive, "wb") as out:
            while True:
                chunk = response.read(1 << 20)
                if not chunk:
                    break
                out.write(chunk)
    target = work / name.replace(".tar.gz", "")
    if not target.exists():
        target.mkdir()
        with tarfile.open(archive) as tar:
            tar.extractall(target, filter="data")
    return target


def main():
    if len(sys.argv) != 2:
        sys.stderr.write(__doc__)
        return 1
    out_dir = pathlib.Path(sys.argv[1])
    work = pathlib.Path(tempfile.gettempdir()) / "wp81-az-corpora"
    work.mkdir(exist_ok=True)

    counts = collections.Counter()
    sentences = work / "az-sentences.txt.gz"
    word_re = re.compile(r"[^" + re.escape("".join(sorted(ALPHABET))) + r"]+")
    with gzip.open(sentences, "wt", encoding="utf-8") as lines:
        for url in CORPORA:
            folder = fetch(url, work)
            for path in folder.rglob("*-sentences.txt"):
                with open(path, encoding="utf-8", errors="ignore") as handle:
                    for row in handle:
                        parts = row.rstrip("\n").split("\t", 1)
                        if len(parts) != 2:
                            continue
                        text = az_lower(parts[1])
                        lines.write(text + "\n")
                        for word in word_re.split(text):
                            if word:
                                counts[word] += 1

    freq = work / "az_full.txt"
    with open(freq, "w", encoding="utf-8") as handle:
        for word, count in counts.most_common():
            handle.write("%s %d\n" % (word, count))
    sys.stderr.write("%d distinct words\n" % len(counts))

    build_dict.ALPHABETS["az"] = ALPHABET
    build_dict.SOURCE = freq.as_uri().replace("az_full.txt", "{0}_full.txt")
    build_bigrams.SOURCE = sentences.as_uri().replace("az-sentences", "{0}-sentences")

    sys.argv = ["build_dict.py", "az", str(out_dir / "az.trie")]
    result = build_dict.main()
    if result:
        return result
    sys.argv = ["build_bigrams.py", "az", str(out_dir / "az.bigrams")]
    return build_bigrams.main()


if __name__ == "__main__":
    sys.exit(main() or 0)
