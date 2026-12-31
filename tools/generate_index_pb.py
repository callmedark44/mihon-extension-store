#!/usr/bin/env python3
"""Regenerate index.pb (gzip'd protobuf) from index.json.

Schema is Mihon's NetworkExtensionStore as published by keiyoushi:
store fields 1 name, 2 badgeLabel, 3 signingKey, 4 contact{1 website},
5 iconUrl, 101 extensionList{1 extensions[]}; extension fields 1 name,
2 packageName, 3 resources{1 apkUrl, 2 iconUrl}, 4 extensionLib,
5 versionCode, 6 versionName, 7 contentWarning enum, 8 sources[]
{1 id, 2 name, 3 language, 4 homeUrl}.
"""
import gzip, json, pathlib

CW = {"CONTENT_WARNING_SAFE": 1, "CONTENT_WARNING_MIXED": 2, "CONTENT_WARNING_NSFW": 3}

def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        out.append(b | 0x80 if n else b)
        if not n:
            return bytes(out)

def field(num, payload):
    if isinstance(payload, str):
        payload = payload.encode()
    return varint(num << 3 | 2) + varint(len(payload)) + payload

def field_varint(num, value):
    return varint(num << 3) + varint(value)

def extension(ext):
    resources = field(1, ext["resources"]["apkUrl"]) + field(2, ext["resources"]["iconUrl"])
    out = field(1, ext["name"]) + field(2, ext["packageName"]) + field(3, resources)
    out += field(4, ext["extensionLib"]) + field_varint(5, int(ext["versionCode"]))
    out += field(6, ext["versionName"]) + field_varint(7, CW[ext["contentWarning"]])
    for src in ext["sources"]:
        source = field_varint(1, int(src["id"])) + field(2, src["name"])
        source += field(3, src["language"]) + field(4, src["homeUrl"])
        out += field(8, source)
    return out

def main():
    root = pathlib.Path(__file__).resolve().parent.parent
    index = json.loads((root / "index.json").read_text())
    store = field(1, index["name"]) + field(2, index["badgeLabel"]) + field(3, index["signingKey"])
    store += field(4, field(1, index["contact"]["website"])) + field(5, index["iconUrl"])
    ext_list = b"".join(field(1, extension(e)) for e in index["extensionList"]["extensions"])
    store += field(101, ext_list)
    (root / "index.pb").write_bytes(gzip.compress(store, mtime=0))
    print(f"index.pb regenerated: {len(index['extensionList']['extensions'])} extensions")

if __name__ == "__main__":
    main()
