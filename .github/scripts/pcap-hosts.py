"""Lists every destination in a capture from the emulator's -tcpdump option, with its names.

Usage: python3 -I pcap-hosts.py <pcap> <mark>

<mark> is a second counted from the first packet, such as the moment Okapi was installed. Each
destination address (TCP and QUIC) is printed once, at the second it first appears, marked
"before" or "after" the mark, with every name the capture gives it: the TLS server name of a
connection to it, and the DNS answers that pointed to it. DNS questions are printed as well.
It reads IPv4 over Ethernet, as the emulator writes it (docs/security-observations.md, "What a
fresh install sends on the wire").
"""
import struct
import sys


def packets(path):
    data = open(path, "rb").read()
    end = "<" if struct.unpack("<I", data[:4])[0] in (0xA1B2C3D4, 0xA1B23C4D) else ">"
    nano = struct.unpack(end + "I", data[:4])[0] == 0xA1B23C4D
    at = 24
    while at + 16 <= len(data):
        sec, frac, incl, _ = struct.unpack(end + "IIII", data[at:at + 16])
        at += 16
        yield sec + frac / (1e9 if nano else 1e6), data[at:at + incl]
        at += incl


def name(buf, at):
    labels, end = [], None
    for _ in range(64):
        n = buf[at]
        if n == 0:
            at += 1
            break
        if n & 0xC0 == 0xC0:
            end = end or at + 2
            at = ((n & 0x3F) << 8) | buf[at + 1]
            continue
        labels.append(buf[at + 1:at + 1 + n].decode("ascii", "replace"))
        at += 1 + n
    return ".".join(labels), end or at


def server_name(payload):
    """The server_name of a TLS ClientHello, or None."""
    try:
        if len(payload) < 43 or payload[0] != 0x16 or payload[5] != 0x01:
            return None
        at = 43
        at += 1 + payload[at]
        at += 2 + struct.unpack(">H", payload[at:at + 2])[0]
        at += 1 + payload[at]
        end = at + 2 + struct.unpack(">H", payload[at:at + 2])[0]
        at += 2
        while at + 4 <= end:
            kind, size = struct.unpack(">HH", payload[at:at + 4])
            if kind == 0:
                n = struct.unpack(">H", payload[at + 7:at + 9])[0]
                return payload[at + 9:at + 9 + n].decode("ascii", "replace")
            at += 4 + size
    except (struct.error, IndexError):
        pass
    return None


def main():
    path, mark = sys.argv[1], float(sys.argv[2])
    start = None
    first = {}
    names = {}
    for time, frame in packets(path):
        start = time if start is None else start
        t = time - start
        if len(frame) < 34 or struct.unpack(">H", frame[12:14])[0] != 0x0800:
            continue
        ip = frame[14:]
        proto, dst = ip[9], ".".join(map(str, ip[16:20]))
        body = ip[(ip[0] & 15) * 4:]
        if proto == 17 and len(body) >= 8:
            sport, dport = struct.unpack(">HH", body[:4])
            dns = body[8:]
            try:
                if dport == 53:
                    first.setdefault(("dns", name(dns, 12)[0]), t)
                elif sport == 53:
                    asked, at = name(dns, 12)
                    at += 4
                    for _ in range(struct.unpack(">H", dns[6:8])[0]):
                        _, at = name(dns, at)
                        kind, _, _, size = struct.unpack(">HHIH", dns[at:at + 10])
                        at += 10
                        if kind == 1:
                            names.setdefault(".".join(map(str, dns[at:at + 4])), set()).add(asked)
                        at += size
                elif dport == 443:
                    first.setdefault(("quic", dst), t)
            except (struct.error, IndexError):
                pass
        elif proto == 6 and len(body) >= 20:
            dport, flags = struct.unpack(">H", body[2:4])[0], body[13]
            if flags & 0x02 and not flags & 0x10:
                first.setdefault(("tcp", f"{dst}:{dport}"), t)
            sni = server_name(body[(body[12] >> 4) * 4:])
            if sni:
                names.setdefault(dst, set()).add(sni)
    for (kind, what), t in sorted(first.items(), key=lambda item: item[1]):
        known = "" if kind == "dns" else " " + ",".join(sorted(names.get(what.split(":")[0], {"(no name)"})))
        print(f"{'after' if t >= mark else 'before'} {t:7.1f} {kind} {what}{known}")


main()
