#!/usr/bin/env python3
"""Minimal offline Minecraft 1.20.1 protocol participant for VS physics activation; never judges outcomes.

No renderer, gameplay inputs or invented physics. The optional real-client camera is a separate process.
Packet numbers and login shape are the pinned protocol 763 (1.20/1.20.1).
"""
import io
import socket
import struct
import sys
import zlib


def varint(number):
    result = bytearray()
    while True:
        byte = number & 127
        number >>= 7
        result.append(byte | (128 if number else 0))
        if not number:
            return bytes(result)


def readint(stream):
    result = 0
    for shift in range(0, 35, 7):
        raw = stream.read(1)
        if not raw:
            raise EOFError("participant connection closed")
        byte = raw[0]
        result |= (byte & 127) << shift
        if not byte & 128:
            return result
    raise ValueError("invalid varint")


def string(text):
    data = text.encode("utf-8")
    return varint(len(data)) + data


def participate(port):
    with socket.create_connection(("127.0.0.1", port), timeout=45) as connection:
        stream = connection.makefile("rb")
        compression = None

        def send(packet, body):
            data = varint(packet) + body
            if compression is not None:
                data = varint(len(data)) + zlib.compress(data) if len(data) >= compression else b"\0" + data
            connection.sendall(varint(len(data)) + data)

        send(0, varint(763) + string("127.0.0.1") + struct.pack(">H", port) + varint(2))
        send(0, string("CollisionPilot") + b"\0")
        play = False
        position = [0., 80., 0., 0., 0.]
        while True:
            length = readint(stream)
            if length > 8 * 1024 * 1024:
                raise ValueError("oversize participant packet")
            data = stream.read(length)
            if len(data) != length:
                raise EOFError("truncated participant packet")
            if compression is not None:
                compressed = io.BytesIO(data)
                size = readint(compressed)
                data = zlib.decompress(compressed.read()) if size else compressed.read()
                if len(data) > 32 * 1024 * 1024:
                    raise ValueError("oversize decompressed participant packet")
            packet = io.BytesIO(data)
            kind = readint(packet)
            if not play:
                if kind == 3:
                    compression = readint(packet)
                elif kind == 4:
                    send(2, varint(readint(packet)) + b"\0")
                elif kind == 2:
                    play = True
                    print("COLLISION-PARTICIPANT logged in protocol=763", flush=True)
                elif kind in (0, 1):
                    raise RuntimeError("participant login refused: " + repr(data[:500]))
            elif kind == 0x23:
                send(0x12, packet.read(8))
            elif kind == 0x32:
                send(0x20, packet.read(4))
            elif kind == 0x3c:
                values = struct.unpack(">dddffB", packet.read(33))
                for i in range(5):
                    position[i] = values[i] + (position[i] if values[5] & (1 << i) else 0)
                send(0, varint(readint(packet)))
            elif kind == 0x1a:
                raise RuntimeError("participant disconnected: " + repr(data[:500]))


if __name__ == "__main__":
    participate(int(sys.argv[1]))
