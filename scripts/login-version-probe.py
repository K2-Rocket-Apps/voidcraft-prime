#!/usr/bin/env python3
"""Check an isolated, uncompressed Minecraft server rejects the previous login protocol.

The server must bind localhost, allow the disposable offline probe, and disable login compression.
This sends no gameplay data and deliberately leaves other login queries unanswered.
"""
import argparse
import json
import socket
import struct


def varint(value):
    result = bytearray()
    while value >= 128:
        result.append((value & 127) | 128)
        value >>= 7
    result.append(value)
    return bytes(result)


def read_varint_stream(stream):
    result = 0
    for shift in range(0, 35, 7):
        byte = stream.recv(1)
        if not byte:
            raise EOFError("connection closed")
        result |= (byte[0] & 127) << shift
        if byte[0] < 128:
            return result
    raise ValueError("invalid varint")


def read_varint(data, position=0):
    result = 0
    for shift in range(0, 35, 7):
        byte = data[position]
        position += 1
        result |= (byte & 127) << shift
        if byte < 128:
            return result, position
    raise ValueError("invalid varint")


def receive(stream):
    length = read_varint_stream(stream)
    data = b""
    while len(data) < length:
        chunk = stream.recv(length - len(data))
        if not chunk:
            raise EOFError("truncated packet")
        data += chunk
    return data


def send(stream, data):
    stream.sendall(varint(len(data)) + data)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, required=True)
    args = parser.parse_args()
    with socket.create_connection(("127.0.0.1", args.port), timeout=10) as stream:
        stream.settimeout(45)
        host, name = b"127.0.0.1", b"VersionProbe"
        send(stream, varint(0) + varint(763) + varint(len(host)) + host + struct.pack(">H", args.port) + varint(2))
        send(stream, varint(0) + varint(len(name)) + name + b"\x00")
        protocol = None
        while True:
            packet = receive(stream)
            kind, position = read_varint(packet)
            if kind == 4:
                transaction, position = read_varint(packet, position)
                size, position = read_varint(packet, position)
                channel = packet[position:position + size].decode()
                print("query", channel, flush=True)
                if channel == "voidcraft:login_version":
                    position += size
                    length, position = read_varint(packet, position)
                    if length < 8 or len(packet) - position != length:
                        raise AssertionError("invalid server version payload")
                    protocol = struct.unpack(">i", packet[position:position + 4])[0]
                    if protocol < 1:
                        raise AssertionError("server protocol has no previous version")
                    build = b"probe-old"
                    payload = struct.pack(">ii", protocol - 1, len(build)) + build
                    send(stream, varint(2) + varint(transaction) + b"\x01" + varint(len(payload)) + payload)
            elif kind == 0:
                length, position = read_varint(packet, position)
                reason = packet[position:position + length].decode()
                print("disconnect", reason, flush=True)
                response = json.loads(reason)
                values = response.get("with", [])
                if (protocol is None or response.get("translate") != "voidcraft.login.version_mismatch"
                        or len(values) != 3 or not values[0].startswith(str(protocol) + " (")
                        or values[1] != str(protocol - 1) + " (probe-old)"
                        or values[2] != "https://dev.voidcraft-prime.com/download"):
                    raise AssertionError(reason)
                print("PASS mismatched login rejected", flush=True)
                return
            elif kind == 2:
                raise AssertionError("login succeeded with an older protocol")
            else:
                print("packet", kind, flush=True)


if __name__ == "__main__":
    main()
