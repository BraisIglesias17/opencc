#!/usr/bin/env python3
"""
Genera app/src/main/assets/map_catalog.json con todos los mapas Mapsforge (v5) del
servidor oficial: ruta, tamaño y límites geográficos.

Solo descarga los primeros 64 bytes de cada mapa (cabecera) con peticiones HTTP Range.
Uso: python3 tools/generate_map_catalog.py
"""
import json
import re
import struct
import sys
import time
import urllib.request
from concurrent.futures import ThreadPoolExecutor

BASE = "https://download.mapsforge.org/maps/v5/"
UA = {"User-Agent": "OpenCC-catalog-generator"}
OUT = "app/src/main/assets/map_catalog.json"


def get(url, headers=None):
    req = urllib.request.Request(url, headers={**UA, **(headers or {})})
    with urllib.request.urlopen(req, timeout=30) as r:
        return r.read(), r.headers


def crawl(path=""):
    html, _ = get(BASE + path)
    files = []
    for href in re.findall(r'href="([^"?/][^"]*)"', html.decode()):
        if href.endswith("/"):
            files += crawl(path + href)
        elif href.endswith(".map"):
            files.append(path + href)
    time.sleep(0.1)
    return files


def header(path):
    data, headers = get(BASE + path, {"Range": "bytes=0-63"})
    if data[:20] != b"mapsforge binary OSM":
        raise ValueError(f"cabecera inválida: {path}")
    size = int(headers["Content-Range"].split("/")[-1])
    min_lat, min_lon, max_lat, max_lon = struct.unpack(">iiii", data[44:60])
    return {
        "path": path,
        "size": size,
        "minLat": min_lat / 1e6,
        "minLon": min_lon / 1e6,
        "maxLat": max_lat / 1e6,
        "maxLon": max_lon / 1e6,
    }


def main():
    paths = sorted(crawl())
    print(f"{len(paths)} mapas", file=sys.stderr)
    with ThreadPoolExecutor(4) as ex:
        entries = list(ex.map(header, paths))
    with open(OUT, "w") as f:
        json.dump({"base": BASE, "maps": entries}, f, separators=(",", ":"))
    print(f"Escrito {OUT}", file=sys.stderr)


if __name__ == "__main__":
    main()
