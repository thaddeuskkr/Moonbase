"""Opt-in, loopback-only Paper 26.3 through 26.4.1 smoke test. Python 3.11+, Java 25, no Python packages."""

import argparse
import asyncio
import hashlib
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import socket
import struct
import tempfile
import uuid
from zipfile import ZipFile

# Clientbound play packet IDs in order: keepalive, chunk batch end, position, system chat, disconnect.
PLAY_PACKETS = {
    777: (45, 11, 73, 124, 32),
    778: (46, 12, 74, 125, 33),
    779: (46, 12, 74, 125, 33),
}
# Clientbound mob effect update and removal.
EFFECT_PACKETS = {777: (135, 79), 778: (136, 80), 779: (136, 80)}
DIALOG = b"paper:dialog_click_callback"


def varint(number):
    if number < 128:
        return bytes([number])
    return bytes([128 | (number & 127)]) + varint(number >> 7)


def text(value):
    data = value.encode()
    return varint(len(data)) + data


async def read_number(reader):
    result = 0
    for shift in range(0, 35, 7):
        byte = (await reader.readexactly(1))[0]
        result |= (byte & 127) << shift
        if byte < 128:
            return result
    raise ValueError("Invalid VarInt")


class Client:
    """Only the offline-mode login, configuration and play packets used in this test."""

    def __init__(self, name, protocol):
        self.protocol = protocol
        self.name = name
        self.messages = asyncio.Queue()
        self.effects = asyncio.Queue()

    def send(self, packet, data=b""):
        frame = varint(packet) + data
        self.writer.write(varint(len(frame)) + frame)

    async def receive(self):
        length = await read_number(self.reader)
        packet = await read_number(self.reader)
        return packet, await self.reader.readexactly(length - len(varint(packet)))

    async def connect(self, port):
        self.reader, self.writer = await asyncio.open_connection("127.0.0.1", port)
        self.send(0, varint(self.protocol) + text("localhost") + struct.pack(">HB", port, 2))
        self.send(0, text(self.name) + uuid.uuid4().bytes)
        packet, payload = await self.receive()
        if packet != 2:
            raise RuntimeError(f"Offline login failed: {packet}, {payload[:150]!r}")
        self.send(3)
        self.send(0, text("en_us") + bytes([3, 0, 1, 127, 1, 0, 1, 0]))
        while True:
            packet, data = await self.receive()
            if packet == 3:
                self.send(3)
                break
            if packet in (4, 5):
                self.send(packet, data)
            elif packet == 15:
                self.send(7, varint(0))  # no known packs
            elif packet == 2:
                raise RuntimeError(f"Configuration failed: {data[:150]!r}")
        self.task = asyncio.create_task(self.play())
        await self.expect(b"ready")

    async def play(self):
        keepalive, batch_end, position, chat, disconnect = PLAY_PACKETS[self.protocol]
        try:
            while True:
                packet, data = await self.receive()
                if packet == keepalive:
                    self.send(28, data)  # keepalive
                elif packet == batch_end:
                    self.send(11, struct.pack(">f", 10))  # chunk batch
                elif packet == position:
                    # Acknowledge position ID and echo coordinates and rotation.
                    end = next(i + 1 for i, byte in enumerate(data) if byte < 128)
                    self.send(0, data[:end + 24] + data[end + 48:end + 56])
                    self.send(44)
                    self.messages.put_nowait(b"ready")
                elif packet in EFFECT_PACKETS[self.protocol]:
                    self.effects.put_nowait((packet, data))
                elif packet == chat or DIALOG in data:
                    self.messages.put_nowait(data)
                elif packet == disconnect:
                    raise RuntimeError(f"{self.name} disconnected: {data[:150]!r}")
        except Exception as error:
            self.messages.put_nowait(error)

    def command(self, command):
        self.send(7, text(command))

    async def expect(self, fragment):
        last = None
        try:
            async with asyncio.timeout(12):
                while True:
                    last = await self.messages.get()
                    if isinstance(last, Exception):
                        raise last
                    if fragment in last:
                        return last
        except TimeoutError:
            raise RuntimeError(f"{self.name} expected {fragment!r}. Last response: {str(last)[-300:]}") from None

    async def submit(self, command, password):
        self.command(command)
        dialog = await self.expect(DIALOG)
        # Paper queues new callbacks until the next tick. A loopback reply can arrive sooner.
        await asyncio.sleep(0.2)
        # Paper sends the one-shot callback UUID as an NBT int array. Return that
        # field and the same text field a vanilla client would submit.
        marker = b"\x0b\x00\x02id\x00\x00\x00\x04"
        start = dialog.index(marker)
        tag = b"\x0a" + dialog[start:start + len(marker) + 16]
        tag += b"\x08\x00\x08password" + struct.pack(">H", len(password)) + password + b"\x00"
        self.send(68, text(DIALOG.decode()) + varint(len(tag)) + tag)

    async def close(self):
        self.task.cancel()
        self.writer.close()
        await self.writer.wait_closed()


async def check_fullbright(host):
    update, remove = EFFECT_PACKETS[host.protocol]
    host.command("moonbase:fullbright on")
    await host.expect(b"Fullbright enabled.")
    packet, effect = await asyncio.wait_for(host.effects.get(), 5)
    # The entity and effect IDs precede amplifier 0, infinite duration and only the blend flag.
    if packet != update or not effect.endswith(bytes.fromhex("00 ff ff ff ff 0f 08")):
        raise RuntimeError(f"Unexpected fullbright effect: {packet}, {effect.hex()}")
    target = effect[:-7]
    host.command('minecraft:execute unless entity @s[nbt={active_effects:[{id:"minecraft:night_vision"}]}] '
                 'run tellraw @s "client only"')
    await host.expect(b"client only")
    host.command("moonbase settings fullbright off")
    await host.expect(b"/moonbase settings fullbright on")
    async with asyncio.timeout(5):
        while await host.effects.get() != (remove, target):
            pass  # A periodic refresh may already be queued.
    host.command("minecraft:effect give @s night_vision 200 1")
    await host.expect(b"commands.effect.give.success")
    packet, potion = await asyncio.wait_for(host.effects.get(), 5)
    if packet != update or not potion.startswith(target + b"\x01"):
        raise RuntimeError("Fullbright did not use the player's Night Vision effect")
    host.command("fullbright")
    await host.expect(b"Fullbright enabled.")
    host.command("fullbright off")
    await host.expect(b"Fullbright disabled.")
    async with asyncio.timeout(5):
        while True:
            packet, restored = await host.effects.get()
            if packet == update and restored.startswith(target + b"\x01"):
                break
    host.command("minecraft:effect clear @s night_vision")
    await host.expect(b"commands.effect.clear")
    print("PASS  Client-only fullbright, settings toggle and existing Night Vision restoration")


async def check_smite_and_kittycannon(host, visitor):
    # Keep a copy of the test volume above the platform, including the air where fire would appear.
    host.command("minecraft:fill -9 63 -9 9 63 9 stone")
    host.command("minecraft:tp @a 0.5 64 0.5 0 0")
    await host.expect(b"ready")
    host.command("minecraft:tp Visitor 3.5 64 3.5")
    host.command("minecraft:fill ~-2 ~ ~7 ~2 ~3 ~7 glass")
    host.command("minecraft:setblock ~ ~ ~6 turtle_egg")
    host.command("minecraft:clone ~-8 ~ ~-8 ~8 ~3 ~8 ~-8 ~12 ~-8")
    await host.expect(b"commands.clone.success")
    unchanged = "if blocks ~-8 ~ ~-8 ~8 ~3 ~8 ~-8 ~12 ~-8 all"
    host.command("smite Visitor")
    await visitor.expect(b"You have been smitten.")
    await asyncio.sleep(0.3)
    host.command(f'minecraft:execute {unchanged} if entity @a[name=Visitor,nbt={{Fire:-20s}}] '
                 'run tellraw @s "no fire"')
    await host.expect(b"no fire")

    host.command("minecraft:item replace entity @s weapon.mainhand with minecraft:stick")
    host.command("pt moonbase:kittycannon")
    await host.expect(b"Left-click with minecraft:stick")
    host.command("ptt")
    await host.expect(b"Power tools disabled.")
    host.send(46)  # ServerboundPunchPacket
    await asyncio.sleep(0.35)
    host.command('minecraft:execute unless entity @e[type=cat,distance=..10] run tellraw @s "stick paused"')
    await host.expect(b"stick paused")
    host.command("moonbase:powertooltoggle")
    await host.expect(b"Power tools enabled.")
    host.send(46)
    await asyncio.sleep(0.35)
    host.command('minecraft:execute positioned ~ ~ ~6 if entity @e[type=cat,distance=..2] '
                 'run tellraw @s "kitten reached wall"')
    await host.expect(b"kitten reached wall")
    await asyncio.sleep(1)
    host.command(f'minecraft:execute {unchanged} unless entity @e[type=cat,distance=..10] '
                 'run tellraw @s "kitten gone and blocks intact"')
    await host.expect(b"kitten gone and blocks intact")
    host.command("moonbase:powertool")
    await host.expect(b"Removed the command from minecraft:stick")
    host.send(46)
    await asyncio.sleep(0.35)
    host.command('minecraft:execute unless entity @e[type=cat,distance=..10] run tellraw @s "stick unbound"')
    await host.expect(b"stick unbound")
    print("PASS  Targeted smite, power tool binding, toggle and removal, kitten flight, cleanup and block preservation")


async def check(port, protocol, original, changed):
    host, visitor = Client("Host", protocol), Client("Visitor", protocol)
    async with asyncio.timeout(40):
        await asyncio.gather(host.connect(port), visitor.connect(port))
    try:
        visitor.command("channel global *")
        await visitor.expect(b"permission")
        host.command("channel global *")
        await host.expect(b"Updated 2")
        await visitor.expect(b"Current channel: global")
        host.command("moonbase:ch l **")
        await host.expect(b"cannot be targeted")
        host.command("moonbase:ch l *")
        await host.expect(b"Updated 2")
        await visitor.expect(b"Current channel: local")
        print("PASS  Channel wildcard, alias and permission checks")
        await check_fullbright(host)
        await check_smite_and_kittycannon(host, visitor)
        host.command("minecraft:item replace entity @s weapon.mainhand with minecraft:diamond_sword")
        host.command("moonbase:enchant sharpness 2")
        await host.expect(b"set to level 2")
        host.command("moonbase:enchant sharpness 0")
        await host.expect(b"has been removed")
        print("PASS  Enchantment lookup, application and removal")
        host.command("moonbase")
        await host.expect(b"/moonbase settings")
        host.command("moonbase staff")
        await host.expect(b"/moonbase doctor")
        host.command("moonbase doctor")
        await host.expect(b"Issues detected")
        host.command("moonbase network")
        await host.expect(b"local configuration")
        host.command("moonbase debug Visitor")
        await host.expect(b"Teleport requests")
        visitor.command("afk on")
        await visitor.expect(b"You are AFK")
        host.command("profile Visitor")
        await host.expect(b"AFK")
        await host.expect(b"Jumps")
        visitor.command("afk off")
        await visitor.expect(b"no longer AFK")
        print("PASS  Staff diagnostics, AFK and profile stats")
        host.command("moonbase settings")
        await host.expect(b"/moonbase settings trusted")
        await host.submit("group create Team ?", original)
        await host.expect(b"Created Team.")
        host.command("group settings")
        await host.expect(b"/group password")
        await host.submit("group password", changed)
        await host.expect(b"Updated Team access to password")
        await visitor.submit("group join Team ?", changed)
        await visitor.expect(b"Joined Team.")
        print("PASS  Dashboards and group password dialog")

        host.command("vanish on")
        await host.expect(b"invisible")
        host.command("global PublicWhileHidden")
        await visitor.expect(b"PublicWhileHidden")
        host.command("gc GroupWhileHidden")
        await visitor.expect(b"GroupWhileHidden")
        visitor.command("msg Host OnlineOnly")
        await visitor.expect(b"not online")
        visitor.command("mail send Host OfflineDelivery")
        await visitor.expect(b"Mail sent")
        host.command("mail")
        await host.expect(b"OfflineDelivery")
        host.command("vanish off")
        await host.expect(b"no longer invisible")
        print("PASS  Vanished speech, online lookup and offline mail")

        host.command("moonbase settings trusted add Visitor")
        grant = await host.expect(b"/moonbase settings trusted remove ")
        remove = re.search(rb"/moonbase settings trusted remove [\da-f-]{36}", grant).group()
        visitor.command("tpa Host")
        await host.expect(b"Automatically accepted")
        await visitor.expect(b"Teleported you to Host")
        visitor.command("tpahere Host")
        await host.expect(b"has requested that you teleport to them")
        print("PASS  Automatic visits and manual summons")

        visitor.command("mail send Host FirstLetter")
        await visitor.expect(b"Mail sent")
        host.command("mail")
        letter = await host.expect(b"FirstLetter")
        delete = re.search(rb"/mail clear [\da-f-]{36}", letter).group()
        visitor.command("mail send Host SecondLetter")
        await visitor.expect(b"Mail sent")
        host.command(delete[1:].decode())
        await host.expect(b"Letter deleted")
        host.command(delete[1:].decode())
        await host.expect(b"no longer in your mailbox")
        host.command("mail")
        await host.expect(b"SecondLetter")
        print("PASS  Stale mail deletion")
    finally:
        await visitor.close()
    try:
        await host.expect(b"left")
        host.command(remove[1:].decode())
        await host.expect("Trusted visitors · 0".encode())
        print("PASS  Offline revocation")
    finally:
        await host.close()


async def run(args, root):
    with ZipFile(args.paper) as launcher:
        protocol = json.loads(launcher.read("version.json"))["protocol_version"]
    if protocol not in PLAY_PACKETS:
        raise ValueError(f"Unsupported Minecraft protocol {protocol}")
    if not re.search(r"(?im)^\s*eula\s*=\s*true\s*$", args.eula.read_text()):
        raise ValueError("Supply an existing accepted Minecraft eula.txt")
    shutil.copy(args.eula, root / "eula.txt")
    shutil.copy(args.paper, root / "paper.jar")
    if args.cached_server:
        for directory in ("cache", "libraries", "versions"):
            shutil.copytree(args.cached_server / directory, root / directory)
    config = root / "plugins/Moonbase"
    config.mkdir(parents=True)
    shutil.copy(args.plugin, root / "plugins/Moonbase.jar")
    (config / "config.yml").write_text("utilities:\n  teleport:\n    request-cooldown-seconds: 0\n"
                                       "  mail:\n    send-cooldown-seconds: 0\n")
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    whitelist = []
    for name in ("Host", "Visitor"):
        offline = uuid.UUID(bytes=hashlib.md5(f"OfflinePlayer:{name}".encode()).digest(), version=3)
        whitelist.append({"name": name, "uuid": str(offline)})
    (root / "whitelist.json").write_text(json.dumps(whitelist))
    (root / "ops.json").write_text(json.dumps([{**whitelist[0], "level": 4, "bypassesPlayerLimit": False}]))
    terrain = json.dumps({"biome": "minecraft:plains", "layers": [
        {"block": "minecraft:bedrock", "height": 1},
        {"block": "minecraft:dirt", "height": 2},
        {"block": "minecraft:grass_block", "height": 1},
    ]})
    (root / "server.properties").write_text(
        f"generator-settings={terrain}\n"
        f"server-ip=127.0.0.1\nserver-port={port}\nwhite-list=true\nonline-mode=false\nenforce-secure-profile=false\n"
        "level-type=minecraft:flat\ndifficulty=hard\nview-distance=3\nsimulation-distance=3\nnetwork-compression-threshold=-1\n"
    )
    original, changed = (secrets.token_hex(12).encode() for _ in range(2))
    log = root / "console.log"
    with log.open("wb") as output:
        server = await asyncio.create_subprocess_exec(
            "java", "-Xmx1G", "-XX:ActiveProcessorCount=2", "-jar", "paper.jar", "--nogui",
            cwd=root, stdin=asyncio.subprocess.PIPE, stdout=output, stderr=output,
            env={k: v for k, v in os.environ.items() if not k.startswith("MOONBASE_")})
        try:
            async with asyncio.timeout(180):
                while b"Done (" not in log.read_bytes():
                    if server.returncode is not None:
                        raise RuntimeError("Paper exited before startup completed")
                    await asyncio.sleep(0.25)
            await check(port, protocol, original, changed)
        finally:
            if server.returncode is None:
                server.stdin.write(b"stop\n")
                try:
                    await asyncio.wait_for(server.wait(), 30)
                except TimeoutError:
                    server.kill()
                    await server.wait()
            for file in (log, root / "logs/latest.log", config / "chat-state.properties"):
                if file.exists() and any(password in file.read_bytes() for password in (original, changed)):
                    raise RuntimeError(f"Group password found in {file.name}")
    errors = [line for line in log.read_text(errors="replace").splitlines() if " ERROR]" in line]
    if server.returncode or errors:
        raise RuntimeError(f"Paper exited with {server.returncode}. Errors: {errors[:5]}")
    print("PASS  Shutdown and password log check")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--paper", required=True, type=Path, help="Paper 26.3 through 26.4.1 launcher jar")
    parser.add_argument("--plugin", required=True, type=Path, help="Moonbase Paper jar")
    parser.add_argument("--eula", required=True, type=Path, help="Previously accepted Minecraft eula.txt")
    parser.add_argument("--cached-server", type=Path, help="Reuse cached launcher files from a matching server folder")
    with tempfile.TemporaryDirectory(prefix="moonbase-paper-") as folder:
        asyncio.run(run(parser.parse_args(), Path(folder)))
