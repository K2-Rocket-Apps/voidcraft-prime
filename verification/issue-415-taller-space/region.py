"""A small Anvil/NBT reader, enough to look inside the region files of voidcraft:space.

Used to establish, from the bytes on disk and not from the game's own reading of them, what a save holds:
which sections are stored and at what absolute Y, how big a stored chunk is, and what its heightmaps hold.
"""
import os
import struct
import zlib

TAG_END, TAG_BYTE, TAG_SHORT, TAG_INT, TAG_LONG, TAG_FLOAT, TAG_DOUBLE, TAG_BYTE_ARRAY, TAG_STRING, TAG_LIST, \
    TAG_COMPOUND, TAG_INT_ARRAY, TAG_LONG_ARRAY = range(13)


class Reader:
    def __init__(self, data):
        self.data = data
        self.pos = 0

    def take(self, fmt):
        size = struct.calcsize(fmt)
        value = struct.unpack_from(fmt, self.data, self.pos)
        self.pos += size
        return value[0] if len(value) == 1 else value

    def string(self):
        length = self.take(">H")
        text = self.data[self.pos:self.pos + length].decode("utf-8", "replace")
        self.pos += length
        return text

    def payload(self, tag):
        if tag == TAG_BYTE:
            return self.take(">b")
        if tag == TAG_SHORT:
            return self.take(">h")
        if tag == TAG_INT:
            return self.take(">i")
        if tag == TAG_LONG:
            return self.take(">q")
        if tag == TAG_FLOAT:
            return self.take(">f")
        if tag == TAG_DOUBLE:
            return self.take(">d")
        if tag == TAG_BYTE_ARRAY:
            length = self.take(">i")
            value = self.data[self.pos:self.pos + length]
            self.pos += length
            return value
        if tag == TAG_STRING:
            return self.string()
        if tag == TAG_LIST:
            inner = self.take(">b")
            length = self.take(">i")
            return [self.payload(inner) for _ in range(length)]
        if tag == TAG_COMPOUND:
            out = {}
            while True:
                child = self.take(">b")
                if child == TAG_END:
                    return out
                name = self.string()
                out[name] = self.payload(child)
        if tag == TAG_INT_ARRAY:
            length = self.take(">i")
            return list(struct.unpack_from(">%di" % length, self.data, self.advance(4 * length)))
        if tag == TAG_LONG_ARRAY:
            length = self.take(">i")
            return list(struct.unpack_from(">%dq" % length, self.data, self.advance(8 * length)))
        raise ValueError("unknown tag %d at %d" % (tag, self.pos))

    def advance(self, count):
        start = self.pos
        self.pos += count
        return start


def parse_nbt(data):
    reader = Reader(data)
    tag = reader.take(">b")
    reader.string()
    return reader.payload(tag)


def chunks(path):
    """Yield (local_x, local_z, sectors, compressed_length, nbt_bytes) for every chunk in a region file."""
    with open(path, "rb") as handle:
        header = handle.read(4096)
        if len(header) < 4096:
            return  # a region file that was opened and never written
        for index in range(1024):
            entry = struct.unpack_from(">I", header, index * 4)[0]
            offset, sectors = entry >> 8, entry & 0xFF
            if offset == 0:
                continue
            handle.seek(offset * 4096)
            length, scheme = struct.unpack(">IB", handle.read(5))
            raw = handle.read(length - 1)
            data = zlib.decompress(raw) if scheme == 2 else (raw if scheme == 3 else None)
            yield index % 32, index // 32, sectors, length - 1, data


def region_coords(path):
    parts = os.path.basename(path).split(".")
    return int(parts[1]), int(parts[2])


def chunk_nbt(region_dir, chunk_x, chunk_z):
    """The decoded NBT of one chunk, or None if it is not stored."""
    path = os.path.join(region_dir, "r.%d.%d.mca" % (chunk_x >> 5, chunk_z >> 5))
    if not os.path.exists(path):
        return None
    for lx, lz, _, _, data in chunks(path):
        if lx == (chunk_x & 31) and lz == (chunk_z & 31):
            return parse_nbt(data)
    return None


def describe(nbt):
    """A compact summary of one chunk's stored NBT."""
    sections = nbt.get("sections", [])
    detail = {}
    for section in sections:
        y = section.get("Y")
        states = section.get("block_states", {})
        palette = [entry.get("Name") for entry in states.get("palette", [])]
        detail[y] = {"palette": palette, "hasData": "data" in states,
                     "blockLight": len(section["BlockLight"]) if "BlockLight" in section else 0}
    maps = {name: len(values) for name, values in nbt.get("Heightmaps", {}).items()}
    return {"status": nbt.get("Status"), "isLightOn": nbt.get("isLightOn"), "yPos": nbt.get("yPos"),
            "sectionCount": len(sections), "sections": detail, "heightmapLongs": maps}


def summarize_dir(region_dir):
    """Totals over a directory: chunks stored, sectors, compressed bytes, uncompressed NBT bytes."""
    total = {"files": 0, "chunks": 0, "sectors": 0, "compressedBytes": 0, "nbtBytes": 0, "fileBytes": 0}
    if not os.path.isdir(region_dir):
        return total
    for name in sorted(os.listdir(region_dir)):
        if not name.endswith(".mca"):
            continue
        path = os.path.join(region_dir, name)
        total["files"] += 1
        total["fileBytes"] += os.path.getsize(path)
        for _, _, sectors, compressed, data in chunks(path):
            total["chunks"] += 1
            total["sectors"] += sectors
            total["compressedBytes"] += compressed
            total["nbtBytes"] += len(data) if data is not None else 0
    return total
