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
import time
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


MENU_ACTION = re.compile(rb"moonbase:menu/open/[a-z]+")


class Client:
    """Only the offline-mode login, configuration and play packets used in this test."""

    def __init__(self, name, protocol):
        self.protocol = protocol
        self.name = name
        self.messages = asyncio.Queue()
        self.suggestions = asyncio.Queue()
        self.command_tree = b""
        self.effects = asyncio.Queue()
        self.clocks = []
        self.weather = []
        self.hud = []
        self.bars = []
        self.muted_message_received = False
        self.height_warnings = 0
        self.use_sequence = 0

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
        self.pause_actions = []
        while True:
            packet, data = await self.receive()
            if b"moonbase:settings" in data and b"tkMC Settings" in data:
                if b"Save locations and teleport back to them." not in data:
                    raise RuntimeError("Missing home tooltip in the pause menu")
                if b"minecraft:items" not in data or b"minecraft:item/ender_pearl" not in data:
                    raise RuntimeError("Missing pause menu item sprites")
                self.pause_actions = MENU_ACTION.findall(data)
                if b"moonbase:menu/open/friends" not in self.pause_actions:
                    raise RuntimeError("Missing Friends shortcut in the pause menu")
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
                if packet == chat and b"build.tooHigh" in data:
                    self.height_warnings += 1
                if packet == (115 if self.protocol == 777 else 116):
                    self.clocks.append(data)
                if packet == (39 if self.protocol == 777 else 40):
                    self.weather.append(data)
                if packet == (89 if self.protocol == 777 else 90):
                    self.hud.append(data)
                if packet == (9 if self.protocol == 777 else 10):
                    self.bars.append(data)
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
                elif packet == (15 if self.protocol == 777 else 16):
                    self.suggestions.put_nowait(data)
                elif packet == (16 if self.protocol == 777 else 17):
                    self.command_tree = data
                elif packet in EFFECT_PACKETS[self.protocol]:
                    self.effects.put_nowait((packet, data))
                elif packet == chat or DIALOG in data or b"multi_action" in data:
                    if b"MutedCrewMessage" in data:
                        self.muted_message_received = True
                    self.messages.put_nowait(data)
                elif packet == disconnect:
                    raise RuntimeError(f"{self.name} disconnected: {data[:150]!r}")
        except Exception as error:
            self.messages.put_nowait(error)

    def use_block(self, position, face, x, y, z, hand=0):
        self.use_sequence += 1
        self.send(66, struct.pack(">BQBfffBB", hand, position, face, x, y, z, 0, 0) + varint(self.use_sequence))

    def command(self, command):
        self.send(7, text(command))

    def chat(self, message):
        # Offline clients send no signature and have no signed messages to acknowledge.
        self.send(9, text(message) + struct.pack(">qq", time.time_ns() // 1_000_000, 0) + bytes(6))

    async def complete(self, command, expected):
        """Check one plain suggestion and the exact word Minecraft would replace."""
        self.send(15, varint(1) + text(command))
        packet = await asyncio.wait_for(self.suggestions.get(), 5)
        start = command.rindex(" ") + 1
        header = varint(1) + varint(start) + varint(len(command) - start) + varint(1)
        if packet != header + text(expected) + bytes([0]):
            raise RuntimeError(f"Unexpected completion for {command!r}: {packet[:100]!r}")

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

    def click(self, action, **fields):
        tag = bytearray(b"\x0a")
        for name, value in fields.items():
            if isinstance(value, float):
                tag.extend(b"\x05" + struct.pack(">H", len(name)) + name.encode() + struct.pack(">f", value))
            else:
                tag.extend(b"\x08" + struct.pack(">H", len(name)) + name.encode()
                           + struct.pack(">H", len(value.encode())) + value.encode())
        tag.append(0)
        self.send(68, text(action) + varint(len(tag)) + tag)

    async def page(self, label):
        data = await self.expect(b"multi_action")
        if label not in data or b"after_action" not in data or b"none" not in data or b"Save changes" in data:
            raise RuntimeError(f"Expected persistent page {label!r}: {data[:500]!r}")
        self.current_page = data
        # Leave enough time between clicks to stay below the per-player limit of 16 per second.
        await asyncio.sleep(0.075)
        if b"run_command" in data or b"/moonbase" in data or b"minecraft:dynamic/custom" not in data:
            raise RuntimeError(f"Expected native dialog for {label!r}: {data[:300]!r}")
        if b"minecraft:boolean" in data:
            raise RuntimeError("Native settings must use cycling buttons")
        if b"Automatic AFK Detection" in data or b"Confirm before Teleporting" in data or b"Private Messages" in data:
            if b"minecraft:single_option" in data or (b"green" not in data and b"red" not in data):
                raise RuntimeError(f"Expected immediate toggle actions on {label!r}")
        # Back is a regular action. Escape must never send a navigation request.
        start = data.index(b"\x09\x00\x07actions\x0a") + 11
        count = int.from_bytes(data[start:start + 4], "big")
        if data.count(b"\x00\x07tooltip") != count + int(b"exit_action" in data):
            raise RuntimeError(f"Expected a tooltip on each button for {label!r}")
        buttons = [token.decode() for token in re.findall(rb"moonbase:menu/[a-f0-9-]{36}", data[start + 4:])[:count]]
        if b"Back" in data and b"exit_action" not in data:
            self.back = buttons.pop()
        return buttons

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


def require_heads(client, count=1, name=None):
    # The vanilla codec omits the object type and writes the profile UUID as four ints.
    marker = b"\x0a\x00\x06player\x0b\x00\x02id\x00\x00\x00\x04"
    if name:
        marker += uuid.UUID(bytes=hashlib.md5(("OfflinePlayer:" + name).encode()).digest(), version=3).bytes
    if client.current_page.count(marker) < count:
        raise RuntimeError(f"Missing player heads on {client.current_page[:1200]!r}")


async def open_settings(client, section):
    client.click("moonbase:menu/open/settings")
    buttons = await client.page(section)
    labels = [b"Teleport Settings", b"Friends Settings", b"Chat Settings", b"Gameplay Settings"]
    visible = [label for label in labels if label in client.current_page]
    client.click(buttons[visible.index(section)])


async def teleport_menu(sender, target, *, summon):
    sender.click("moonbase:menu/open/teleport")
    players = await sender.page(target.name.encode())
    require_heads(sender, name=target.name)
    sender.click(players[0])
    actions = await sender.page(b"Ask to Teleport to Them")
    if (b"Ask Them to Teleport to You" in sender.current_page) != summon:
        raise RuntimeError("Unexpected teleport directions")
    sender.click(actions[int(summon)])
    await sender.expect(b"Request sent")
    await target.expect(b"has requested that you teleport to them" if summon else b"has requested to teleport to you")
    target.command(f"tpdeny {sender.name}")
    await target.expect(b"request denied")


async def friend_picker(sender, target):
    sender.click("moonbase:menu/open/friends")
    friends = await sender.page(b"Send Friend Request")
    sender.click(friends[0])
    players = await sender.page(target.name.encode() if target else b"Nobody is available")
    if b"minecraft:text" in sender.current_page or len(players) != (2 if target else 1):
        raise RuntimeError("Expected only eligible player buttons and Refresh")
    if target:
        require_heads(sender, name=target.name)
        return players[0]


async def settings_commands(host, visitor):
    # Use only typed commands, including the confirmation for a backend-owned command.
    for command, reply in [
        ("settings textmode on", b"/moonbase settings textmode off"),
        ("settings", b"/moonbase settings gameplay"),
        ("settings timeout 17", b"17 min"),
        ("settings threshold 19", b"19%"),
        ("settings personaltime noon", b"Personal Time " + "· Noon".encode()),
        ("settings personalweather rain", b"Personal Weather " + "· Rain".encode()),
        ("settings personaltime server", b"Personal Time " + "· Server".encode()),
        ("settings personalweather server", b"Personal Weather " + "· Server".encode()),
        ("settings visits both", b"Friends or Group"),
        ("settings visits anyone", b"Teleport Requests " + "· Anyone".encode()),
        ("settings tpconfirm on", b"/moonbase settings tpconfirm off"),
    ]:
        host.command("moonbase " + command)
        await host.expect(reply)
    host.command("bed")
    await host.expect(b"/moonbase:bed !confirm")
    host.command("moonbase:bed !confirm")
    await host.expect(b"Your bed is either unset, missing or blocked")
    host.command("moonbase settings tpconfirm off")
    await host.expect(b"/moonbase settings tpconfirm on")
    host.command("moonbase friends available")
    await host.expect(visitor.name.encode())
    await host.complete("/moonbase friends request V", visitor.name)
    await host.complete("/moonbase:friend add V", visitor.name)
    await host.complete("/moonbase msg V", visitor.name)
    await visitor.complete("/moonbase settings visits bo", "both")
    host.command("moonbase friends request " + visitor.name)
    await host.expect(b"Friend request sent")
    visitor.command("moonbase friends received")
    await visitor.expect(b"Decline " + host.name.encode())
    await visitor.complete("/moonbase friends decline H", host.name)
    visitor.command("moonbase friends decline " + host.name)
    await visitor.expect(b"Friend request declined")
    host.command("moonbase settings textmode off")
    await host.expect(b"/moonbase settings textmode on")
    print("PASS  Chat settings, audiences, friend requests and typed bed confirmation")


async def friend_settings(host, visitor):
    stale = await friend_picker(host, visitor)
    await open_settings(visitor, b"Friends Settings")
    settings = await visitor.page(b"Allow Friend Requests")
    visitor.click(settings[0])
    await visitor.page(b"OFF")
    host.click(stale)
    await host.page(b"no longer available")
    await friend_picker(host, None)
    await open_settings(visitor, b"Friends Settings")
    settings = await visitor.page(b"Allow Friend Requests")
    visitor.click(settings[0])
    await visitor.page(b"Allow Friend Requests")
    if visitor.current_page.count(b"OFF") != 2:
        raise RuntimeError("Only the join and leave alerts should start disabled")
    print("PASS  Friend request opt-out and re-enabling")


async def friends_menu(host, visitor):
    for decision in (1, 0):
        send = await friend_picker(host, visitor)
        if not decision:
            host.click(host.back)
            await host.page(b"Sent Requests (0)")
            send = await friend_picker(host, visitor)
        host.click(send)
        await host.page(b"Friend request sent")
        if b"1 online" in host.current_page:
            raise RuntimeError("A pending request granted friend presence")
        visitor.click("moonbase:menu/open/friends")
        friends = await visitor.page(b"Friend Requests (1)")
        visitor.click(friends[1])
        requests = await visitor.page(host.name.encode())
        require_heads(visitor, name=host.name)
        visitor.click(requests[0])
        choose = await visitor.page(b"Accept Request")
        visitor.click(choose[decision])
        await visitor.page(b"Friend request declined" if decision else b"Friend request accepted")
    host.click("moonbase:menu/open/friends")
    await host.page(b"1 online")
    require_heads(host, name=visitor.name)
    if visitor.name.encode() not in host.current_page:
        raise RuntimeError("Missing friend after acceptance")
    print("PASS  Friend requests, decline, acceptance and online status")


async def friend_actions(player):
    player.click("moonbase:menu/open/friends")
    friends = await player.page(b"1 online")
    player.click(friends[0])
    actions = await player.page(b"Send Message")
    require_heads(player)
    if b"minecraft:item/feather" not in player.current_page:
        raise RuntimeError("Missing message button icon")
    for label in (b"Ask to Teleport to Them", b"Ask Them to Teleport to You", b"Invite to Group", b"View Stats", b"Remove Friend"):
        if label not in player.current_page:
            raise RuntimeError(f"Missing friend action {label!r}")
    return actions


async def offline_friend(port, protocol, tag=""):
    sender = Client("PostA" + tag, protocol)
    friend = Client("PostB" + tag, protocol)
    await sender.connect(port)
    await friend.connect(port)
    try:
        await asyncio.sleep(1.2)
        await friends_menu(sender, friend)
        await open_settings(sender, b"Friends Settings")
        settings = await sender.page(b"Friend Join Alerts")
        sender.click(settings[3])
        settings = await sender.page(b"Friend Leave Alerts")
        sender.click(settings[4])
        await sender.page(b"Friend Join Alerts")
        if b"OFF" in sender.current_page:
            raise RuntimeError("Friend presence alerts stayed disabled")
        await asyncio.sleep(3.3)
        await friend.close()
        notice = await sender.expect(b"left the game.")
        if b"Your friend" not in notice or friend.name.encode() not in notice:
            raise RuntimeError("Missing friend leave alert")
        await asyncio.sleep(1.0)
        sender.click("moonbase:menu/open/friends")
        friends = await sender.page(b"0 online")
        sender.click(friends[0])
        actions = await sender.page(b"Last online")
        require_heads(sender, name=friend.name)
        if b"unknown" in sender.current_page or b"Send Message" in sender.current_page or b"Ask to Teleport to Them" in sender.current_page:
            raise RuntimeError("Incorrect offline friend card")
        if b"Auto-Accept Teleport Requests" not in sender.current_page:
            raise RuntimeError("Missing offline auto-accept switch")
        sender.click(actions[-2])
        actions = await sender.page(b"ON")
        sender.click(actions[1])
        await sender.page(b"Jumps")
        if friend.name.encode() not in sender.current_page or b"Offline" not in sender.current_page:
            raise RuntimeError("Missing saved friend stats")
        sender.click(sender.back)
        actions = await sender.page(b"Send Mail")
        sender.click(actions[0])
        compose = await sender.page(b"Mail to")
        text = "/help  $5 café $(message)"
        sender.click(compose[0], message=text)
        await sender.expect(b"Mail sent")
        friend = Client("PostB" + tag, protocol)
        await friend.connect(port)
        notice = await sender.expect(b"joined the game.")
        if b"Your friend" not in notice or friend.name.encode() not in notice:
            raise RuntimeError("Missing friend join alert")
        print("PASS  Friend join and leave alerts enabled through Friends Settings")
        await asyncio.sleep(1.2)
        friend.command("mail read")
        await friend.expect(text.encode())
        actions = await friend_actions(friend)
        friend.click(actions[1])
        await sender.expect(b"Automatically accepted")
        await friend.expect(b"Teleported you to " + sender.name.encode())
        await remove_friend(sender, friend)
        sender.command("moonbase settings trusted")
        await sender.expect("Auto-Accept Teleport Requests · 0".encode())
        print("PASS  Offline auto-accept, reconnect and revocation by the other friend")
        print("PASS  Last online, offline stats, native mail and mailbox after reconnect")
    finally:
        await sender.close()
        await friend.close()


async def message_friend(host, visitor):
    actions = await friend_actions(host)
    host.click(actions[4])
    await host.page(visitor.name.encode())
    if b"Jumps" not in host.current_page or b"Look Up Player" in host.current_page:
        raise RuntimeError("Expected a dedicated friend profile with current stats")
    host.click(host.back)
    actions = await host.page(b"Send Message")
    host.click(actions[0])
    compose = await host.page(b"Private Message")
    message = "/help  café $5 $(name)"
    host.click(compose[0], message=message)
    await visitor.expect(message.encode())
    print("PASS  Friend stats, Back and literal private message")


async def remove_friend(host, visitor):
    actions = await friend_actions(visitor)
    visitor.click(actions[-1])
    remove = await visitor.page(b"ends the friendship")
    visitor.click(remove[0])
    await visitor.page(b"Friend removed")
    host.click("moonbase:menu/open/friends")
    await host.page(b"0 online")
    if visitor.name.encode() in host.current_page:
        raise RuntimeError("Removal did not update both lists")
    print("PASS  Two-sided removal")


async def password_menu(host, visitor, original, changed):
    host.click("moonbase:menu/open/groups")
    groups = await host.page(b"Create Group")
    host.click(groups[0])
    create = await host.page(b"Group Name")
    host.click(create[0], name="HiddenCrew", access="password")
    password = await host.page(b"Group Password")
    host.click(password[0], password=original.decode())
    overview = await host.page(b"Group created")
    host.click(overview[-4])
    access = await host.page(b"Change Password")
    host.click(access[0])
    password = await host.page(b"Set Password")
    host.click(password[0], password=changed.decode())
    overview = await host.page(b"Password updated")
    visitor.click("moonbase:menu/open/groups")
    groups = await visitor.page(b"Join with Password")
    visitor.click(groups[3])
    join = await visitor.page(b"Group Password")
    visitor.click(join[0], name="HiddenCrew", password=original.decode())
    await visitor.page(b"Check the group name and password")
    host.click(overview[-4])
    access = await host.page(b"Change Password")
    host.click(access[1])
    await host.page(b"ON")
    visitor.click("moonbase:menu/open/groups")
    groups = await visitor.page(b"Browse Groups")
    visitor.click(groups[2])
    listed = await visitor.page(b"HiddenCrew")
    visitor.click(listed[0])
    password = await visitor.page(b"Group Password")
    visitor.click(password[0], password=changed.decode())
    await visitor.page(b"Joined HiddenCrew")
    if b"Access & Password" in visitor.current_page:
        raise RuntimeError("Member has access to owner controls")
    host.click(host.back)
    overview = await host.page(b"Access & Password")
    host.click(overview[-1])
    confirm = await host.page(b"Disband HiddenCrew?")
    host.click(confirm[0])
    await host.page(b"Create Group")
    print("PASS  Password creation, rotation, old password rejection, listing and joining")


async def group_menu(host, visitor):
    host.click("moonbase:menu/open/groups")
    groups = await host.page(b"Create Group")
    host.click(groups[0])
    create = await host.page(b"Group Name")
    host.click(create[0], name="TestCrew", access="invite-only")
    overview = await host.page(b"Group created")
    host.click(overview[1])
    invite = await host.page(visitor.name.encode())
    require_heads(host, name=visitor.name)
    if len(invite) != 2 or b"minecraft:text" in host.current_page or b"Invite to TestCrew" not in host.current_page:
        raise RuntimeError("Expected the eligible player and Refresh on the group invite page")
    host.click(invite[-1])
    invite = await host.page(visitor.name.encode())
    host.click(invite[0])
    overview = await host.page(b"Invitation sent to " + visitor.name.encode())
    host.click(overview[1])
    await host.page(b"Nobody is available")
    host.click(host.back)
    await host.page(b"Pending Invites")
    print("PASS  Online group invitation picker, refresh, pending exclusion and Back")
    visitor.click("moonbase:menu/open/groups")
    groups = await visitor.page(b"Invitations")
    visitor.click(groups[1])
    invites = await visitor.page(b"TestCrew")
    visitor.click(invites[0])
    decide = await visitor.page(b"Decline Invitation")
    visitor.click(decide[1])
    await visitor.page(b"No pending invitations")
    actions = await friend_actions(host)
    host.click(actions[3])
    invite = await host.page(b"TestCrew")
    host.click(invite[0])
    await host.page(b"Invitation sent")
    host.click("moonbase:menu/open/groups")
    groups = await host.page(b"Browse Groups")
    host.click(groups[-1])
    overview = await host.page(b"Members")
    visitor.click("moonbase:menu/open/groups")
    groups = await visitor.page(b"Invitations")
    visitor.click(groups[1])
    invites = await visitor.page(b"TestCrew")
    visitor.click(invites[0])
    accept = await visitor.page(b"Accept Invitation")
    visitor.click(accept[0])
    await visitor.page(b"Joined TestCrew")
    if b"Banned Players" in visitor.current_page:
        raise RuntimeError("A member could open the ban list")
    actions = await friend_actions(visitor)
    visitor.click(actions[3])
    await visitor.page(b"No groups available")
    if b"TestCrew" in visitor.current_page:
        raise RuntimeError("The invitation picker included a shared group")
    await open_settings(visitor, b"Chat Settings")
    chat = await visitor.page(b"Subscribed Channels")
    visitor.click(chat[-2] if b"Ignored Players" in visitor.current_page else chat[-1])
    channels = await visitor.page(b"TestCrew")
    visitor.click(channels[-1])
    channels = await visitor.page(b"OFF")
    host.command("gc MutedCrewMessage")
    await host.expect(b"MutedCrewMessage")
    visitor.click(channels[-1])
    await visitor.page(b"TestCrew")
    host.command("gc RestoredCrewMessage")
    await visitor.expect(b"RestoredCrewMessage")
    if visitor.muted_message_received:
        raise RuntimeError("A muted group was still delivered")
    host.click(overview[0])
    members = await host.page(visitor.name.encode())
    require_heads(host, 2)
    host.click(members[1])  # Owner first, then the new member.
    profile = await host.page(b"Ban Player")
    host.click(profile[1])
    confirm = await host.page(b"Ban Player?")
    host.click(confirm[0])
    overview = await host.page(b"Banned Players")
    host.click(overview[-3])
    bans = await host.page(visitor.name.encode())
    host.click(bans[0])
    profile = await host.page(b"Unban Player")
    host.click(profile[0])
    confirm = await host.page(b"Unban Player?")
    host.click(confirm[0])
    overview = await host.page(b"Banned Players")
    host.click(overview[-1])
    confirm = await host.page(b"Disband TestCrew?")
    host.click(confirm[0])
    await host.page(b"Create Group")
    print("PASS  Native group management and immediate per-group chat subscriptions")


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


def fixed_noon(client):
    # Set time carries the world age followed by a map of clock IDs to ticks, partial tick and rate.
    for data in client.clocks:
        source = iter(data[8:])

        def number():
            result = 0
            for shift in range(0, 70, 7):
                byte = next(source)
                result |= (byte & 127) << shift
                if byte < 128:
                    return result
            raise RuntimeError("Invalid clock packet")

        for _ in range(number()):
            number()
            ticks = number()
            partial, rate = struct.unpack(">ff", bytes(next(source) for _ in range(8)))
            if ticks % 24000 == 6000 and partial == 0 and rate == 0:
                return True
    return False


def raining(client):
    return any(data[0] == 7 and struct.unpack(">f", data[1:])[0] > 0 for data in client.weather)


async def gameplay_menu(host, visitor, equip):
    await open_settings(host, b"Gameplay Settings")
    buttons = await host.page(b"Coordinates HUD")
    if b"gray" not in host.current_page or b"Personal Weather" not in host.current_page:
        raise RuntimeError("Expected grey Back and personal environment controls")
    for index, field, number, expected in [(2, "timeout", 7.0, b"7 min"), (-3, "threshold", 23.0, b"23%")]:
        host.click(buttons[index])
        slider = await host.page(b"minecraft:number_range")
        host.click(slider[0], **{field: number})
        buttons = await host.page(expected)
    for label in (b"Direction HUD", b"Biome HUD", b"Time HUD", b"Hotbar Refill", b"Click to Sit"):
        if label not in host.current_page:
            raise RuntimeError(f"Missing gameplay option {label}")
    host.click(buttons[-10])
    buttons = await host.page(b"Coordinates HUD")
    host.click(buttons[-4])
    buttons = await host.page(b"Durability Warnings")
    host.clocks.clear()
    host.weather.clear()
    visitor.weather.clear()
    visitor.clocks.clear()
    for index, state in [(-2, b"Dawn"), (-2, b"Noon"), (-1, b"Clear"), (-1, b"Rain")]:
        host.click(buttons[index])
        buttons = await host.page(state)
    await equip()
    await host.expect(b"durability left")
    await asyncio.sleep(1.2)
    if not any(b"X/Y/Z" in data for data in host.hud) or any(b"X/Y/Z" in data for data in visitor.hud):
        raise RuntimeError("Coordinates HUD reached the wrong players")
    if not fixed_noon(host) or fixed_noon(visitor):
        raise RuntimeError("Expected only the first player's clock to stop at noon")
    if not raining(host) or raining(visitor):
        raise RuntimeError("Expected rain only on the first client")
    for index, state in [(-2, b"Sunset"), (-2, b"Midnight"), (-2, b"Server"), (-1, b"Server")]:
        host.click(buttons[index])
        buttons = await host.page(state)
    for index in [-10, -4]:
        host.click(buttons[index])
        buttons = await host.page(b"Durability Warnings")
    for index in (-9, -8, -7):
        host.click(buttons[index])
        buttons = await host.page(b"Time HUD")
    await asyncio.sleep(1.1)
    if b"Plains" not in host.hud[-1] or not re.search(rb"[0-2][0-9]:[0-5][0-9]", host.hud[-1]):
        raise RuntimeError(f"Missing combined HUD: {host.hud[-1]!r}")
    for index in (-9, -8, -7):
        host.click(buttons[index])
        buttons = await host.page(b"Time HUD")
    print("PASS  Grey Back, AFK and durability sliders, low gear, coordinates and personal environment")


async def seats_refill_and_alerts(host, visitor):
    async def boss_packet(action, title=b"", bar_id=None):
        async with asyncio.timeout(5):
            while True:
                for data in visitor.bars:
                    if data[16] == action and title in data and (bar_id is None or data[:16] == bar_id):
                        return data[:16]
                await asyncio.sleep(0.05)

    host.command("alert")
    actions = await host.expect(b"/alert menu countdown")
    if b"run_command" not in actions:
        raise RuntimeError("The alerts menu did not offer a clickable countdown")
    host.command("alert menu countdown")
    await host.expect(b"/alert menu countdown * green bar,chat 1m")
    outputs = await host.expect(b"Outputs")
    if b"discord" in outputs:
        raise RuntimeError("Standalone alert menu offered Discord")
    host.command("alert menu countdown * green bar,chat 1m")
    custom = await host.expect(b"/alert menu countdown * green bar,chat ")
    if b"suggest_command" not in custom:
        raise RuntimeError("The duration editor did not offer a custom duration")
    host.command("alert menu countdown * green bar,chat 3m10s")
    write = await host.expect(b"/alert countdown 3m10s green bar,chat ")
    if b"suggest_command" not in write:
        raise RuntimeError("Write message should fill the chat box")
    host.command("alert countdown 3m10s green bar,chat Treasure hunt")
    await visitor.expect(b"Treasure hunt")
    started = await host.expect(b"Started alert")
    alert_id = re.search(rb"/alert stop ([a-f0-9]{12})", started)[1].decode()
    timer = await boss_packet(0, b"Treasure hunt")
    host.command("moonbase alert show 0 blue bar Welcome")
    await host.expect(b"Started alert")
    persistent = await boss_packet(0, b"Welcome")
    host.command("alert show 1s yellow chat Enjoy")
    await visitor.expect(b"Enjoy")
    await host.expect(b"Alert updated")
    host.command("alert list")
    await host.expect(alert_id.encode())
    await host.expect(b"Welcome")
    if timer == persistent or any(data[16] == 1 and data[:16] in (timer, persistent) for data in visitor.bars):
        raise RuntimeError("An overlapping alert replaced a live bar")
    host.command("alert menu")
    stop = await host.expect(b"/alert stop " + alert_id.encode())
    if b"suggest_command" not in stop or b"Treasure hunt" not in stop:
        raise RuntimeError("The alert preview did not offer a stop confirmation")
    await host.complete("/alert stop " + alert_id[:-1], alert_id)
    host.command("alert stop " + alert_id)
    await boss_packet(1, bar_id=timer)
    host.command("alert list")
    await host.expect(b"Welcome")
    if any(data[16] == 1 and data[:16] == persistent for data in visitor.bars):
        raise RuntimeError("Stopping the countdown also removed the persistent bar")
    host.command("alert stop")
    await boss_packet(1, bar_id=persistent)
    print("PASS  Clickable alerts menu, simultaneous bars, formatted duration, chat, list, stop by ID and stop all")

    host.command("minecraft:fill 9 70 9 17 70 11 stone")
    host.command("minecraft:clear @s")
    host.command("moonbase settings sitting on")
    host.command("moonbase settings refill on")

    def use(y, hand=0):
        # Use the selected hand on the top face at (11, y, 10).
        pos = 11 << 38 | 10 << 12 | y
        host.use_block(pos, 1, 0.5, 1, 0.5, hand)

    warnings = host.height_warnings
    seats = [
        ("air", "10.5 71.0625 10.5"),  # /sit on the stone floor
        ("oak_slab", "11.5 71.5625 10.5"),
        ("oak_stairs[facing=north]", "11.5 71.53125 10.75"),
        ("red_carpet", "11.5 71.125 10.5"),
        ("snow[layers=1]", "11.5 71.1875 10.5"),
        ("snow[layers=4]", "11.5 71.5625 10.5"),
        ("soul_sand", "11.5 72.0625 10.5"),
        ("oak_fence", "11.5 72.0625 10.5"),
        ("oak_slab[type=double]", "11.5 72.0625 10.5"),
    ]
    for block, position in seats:
        host.command("minecraft:tp @s 10.5 71 10.5")
        host.command("minecraft:setblock 11 71 10 " + block)
        await asyncio.sleep(0.6)
        host.send(33, b"\x01")  # On ground
        if block == "air":
            host.command("sit")
        else:
            # Java can send both hands before it acknowledges the mount teleport.
            use(71)
            use(71, 1)
        await asyncio.sleep(0.4)
        host.command(f'minecraft:execute on vehicle positioned {position} '
                     'if entity @s[type=text_display,distance=..0.01] run tellraw Host "seated"')
        await host.expect(b"seated")
        if block == "oak_fence":
            host.command("minecraft:setblock 12 71 10 oak_fence")
            await asyncio.sleep(0.3)
            host.command('minecraft:execute on vehicle if entity @s[type=text_display] run tellraw Host "still seated"')
            await host.expect(b"still seated")
            host.command("minecraft:setblock 12 71 10 air")
        if block == "air":
            # Ordinary displays can still move. Only the seat must stay anchored and single-rider.
            host.command('minecraft:summon text_display 13 71 10 {Tags:["seat_probe"]}')
            host.command("minecraft:tp @e[tag=seat_probe] 12.0 71.0 10.0")
            host.command("minecraft:execute on vehicle run minecraft:ride @e[tag=seat_probe,limit=1] mount @s")
            host.command("minecraft:execute on vehicle run minecraft:tp @s 13.5 72.5 10.5")
            await asyncio.sleep(0.4)
            host.command(f'minecraft:execute on vehicle positioned {position} '
                         'if entity @s[type=text_display,distance=..0.01] '
                         'if entity @e[tag=seat_probe,x=12,y=71,z=10,distance=..0.01] run tellraw Host "seat protected"')
            await host.expect(b"seat protected")
            host.command("minecraft:kill @e[tag=seat_probe]")
            host.send(43, b"\x20")  # Sneak to dismount
        elif block == "oak_slab[type=double]":
            host.command("minecraft:setblock 11 72 10 fire")
        elif block == "oak_slab":
            host.command("minecraft:setblock 11 73 10 stone")  # Lost headroom
        else:
            host.command("minecraft:setblock 11 71 10 air")
        await asyncio.sleep(0.7)
        host.send(43, b"\x00")
        host.command('minecraft:execute unless entity @e[type=text_display,distance=..4] run tellraw Host "seat removed"')
        await host.expect(b"seat removed")
        if block == "oak_slab":
            host.command("minecraft:setblock 11 73 10 air")
        elif block == "oak_slab[type=double]":
            host.command("minecraft:setblock 11 72 10 air")
            host.command("minecraft:setblock 11 71 10 air")
    if host.height_warnings != warnings:
        raise RuntimeError("Sitting triggered a build height warning")
    print("PASS  Text display seat heights, two-hand clicks and cleanup on flat blocks, stairs, slabs, carpet, snow and fences")

    host.command("minecraft:tp @s 10.5 71 10.5")
    host.command("minecraft:item replace entity @s weapon.mainhand with gold_block")
    host.command("minecraft:item replace entity @s inventory.0 with gold_block 19")
    # Wait for the teleport acknowledgement and both inventory changes before placing the block.
    host.command('minecraft:execute if block 11 71 10 air if items entity @s weapon.mainhand gold_block '
                 'if items entity @s inventory.0 gold_block run tellraw Host "refill prepared"')
    await host.expect(b"refill prepared")
    use(70)
    host.command('minecraft:execute if block 11 71 10 gold_block run tellraw Host "block placed"')
    await host.expect(b"block placed")
    # Paper schedules the inventory move for the following tick.
    await asyncio.sleep(0.5)
    host.command('minecraft:execute if block 11 71 10 gold_block unless items entity @s inventory.0 * '
                 'if data entity @s Inventory[{Slot:0b,count:19,id:"minecraft:gold_block"}] run tellraw Host "refilled"')
    await host.expect(b"refilled")
    print("PASS  Hotbar refill moved the matching stack exactly once")


async def sign_edit(host):
    host.command("minecraft:clear @s")
    # The refill test places a gold block between the player and the sign.
    host.command("minecraft:setblock 11 71 10 air")
    host.command("minecraft:setblock 12 71 10 oak_sign[rotation=4]")
    host.command("minecraft:tp @s 10.5 71 10.5 90 0")
    await asyncio.sleep(0.4)
    host.command("moonbase:sign")
    await host.expect(b"Right-click")
    pos = 12 << 38 | 10 << 12 | 71

    host.use_block(pos, 4, 0.4, 0.6, 0.5)
    lines = await host.page(b"Edit Sign")
    host.click("moonbase:menu/close")
    # Face the sign and open the same page directly, without sending a use packet.
    host.command("minecraft:tp @s 10.5 71 10.5 -90 29")
    await asyncio.sleep(0.4)
    host.command("sign")
    lines = await host.page(b"Edit Sign")
    host.click(lines[0])
    save = await host.page(b"Gradient end")
    host.click(save[1], line="Town", color="red", end="gold", style="bold")
    save = await host.page(b"Preview")
    if any(marker not in host.current_page.lower() for marker in (b"town", b"#ff7139", b"bold")):
        raise RuntimeError(f"Missing styled sign preview or draft: {host.current_page[:1800]!r}")
    host.command("minecraft:data get block 12 71 10")
    if b"bold" in await host.expect(b"front_text"):
        raise RuntimeError("Preview changed the sign before Save")
    host.click(save[0], line="Town", color="red", end="gold", style="bold")
    await asyncio.sleep(0.4)
    host.use_block(pos, 4, 0.4, 0.6, 0.5)
    await asyncio.sleep(0.3)
    # The vanilla editor sends all four plain lines. Preserve the first line's gradient.
    host.send(62, struct.pack(">Q", pos) + text("Town") + text("&a<b>Shop") + text("") + text("") + b"\x01")
    await asyncio.sleep(0.4)
    host.command("minecraft:data get block 12 71 10 front_text.messages")
    result = await host.expect(b"Shop")
    if b"&a" in result or any(part not in result for part in (b"green", b"bold", b"gold", b"red")):
        raise RuntimeError(f"Missing mixed formatting or original gradient: {result[:500]!r}")
    host.command("sign")
    lines = await host.page(b"Edit Sign")
    host.click(lines[0])
    await host.page(b"Gradient end")
    if b"<gradient:red:gold>&lTown" not in host.current_page:
        raise RuntimeError(f"Missing editable gradient: {host.current_page[:1200]!r}")
    host.click(host.back)
    lines = await host.page(b"Edit Sign")
    host.click(lines[1])
    save = await host.page(b"Gradient end")
    if b"&a&lShop" not in host.current_page:
        raise RuntimeError(f"Missing editable color and style: {host.current_page[:1200]!r}")
    host.click(save[0], line="&a&lStore", color="none", end="none", style="none")
    await asyncio.sleep(0.5)
    host.command("minecraft:data get block 12 71 10 front_text.messages")
    result = await host.expect(b"Store")
    if b"&a" in result or any(part not in result for part in (b"green", b"bold", b"gold", b"red")):
        raise RuntimeError(f"Formatting lost on edit: {result[:500]!r}")
    host.command("minecraft:data merge block 12 71 10 {is_waxed:1b}")
    host.command("sign")
    await host.expect(b"cannot edit that sign")
    print("PASS  Sign targeting, click fallback, mixed formatting, preview, editable codes and wax protection")


async def check_give(host, visitor):
    host.command("give Visitor stone 2305")
    await host.expect(b"up to 2304 items")
    host.command("give Visitor stone 2304")
    await host.expect(b"Giving 2304")
    await visitor.expect(b"gave you 2304")
    host.command("minecraft:scoreboard objectives add item_count dummy")
    host.command("minecraft:execute store result score Visitor item_count run minecraft:clear Visitor stone 0")
    host.command('minecraft:execute if score Visitor item_count matches 2304 unless entity @e[type=item] '
                 'run tellraw Host "full inventory"')
    await host.expect(b"full inventory")
    host.command("moonbase:give Visitor diamond 64")
    await host.expect(b"Giving 64")
    host.command('minecraft:execute if entity @e[type=item,nbt={Item:{id:"minecraft:diamond",count:64}}] '
                 'run tellraw Host "overflow dropped"')
    await host.expect(b"overflow dropped")
    host.command('minecraft:kill @e[type=item,nbt={Item:{id:"minecraft:diamond"}}]')
    host.command("minecraft:clear Visitor stone")
    print("PASS  Give limit, 36 stacks in inventory and overflow drop")


async def combat_logout(host, visitor):
    host.command("minecraft:tp Visitor ~5 ~ ~")
    host.command("minecraft:item replace entity Visitor weapon.mainhand with minecraft:emerald")
    host.hud.clear()
    visitor.hud.clear()
    visitor.command("afk on")
    await visitor.expect(b"You are AFK")
    host.command("minecraft:damage Visitor 1 minecraft:player_attack by Host")
    await host.expect(b"commands.damage.success")
    await asyncio.sleep(0.7)
    if not all(any(b"Combat: " in data for data in client.hud) for client in (host, visitor)):
        raise RuntimeError("Expected both players to receive the PvP countdown")
    # Wait through a full idle sample after the attack, before the visitor sends any input.
    await asyncio.sleep(3.2)
    host.command("profile Visitor")
    await host.expect(b"AFK")
    visitor.command("spawn")
    await visitor.expect(b"no longer AFK")
    await visitor.expect(b"while in combat")
    visitor.command("afk on")
    await visitor.expect(b"You are AFK")
    visitor.send(43, b"\x01")
    visitor.send(43, b"\x00")
    await visitor.expect(b"no longer AFK")
    print("PASS  AFK survives player damage and clears on command or movement input")
    await open_settings(visitor, b"Gameplay Settings")
    buttons = await visitor.page(b"Combat Timer")
    visitor.click(buttons[-11])  # Restricted controls before the timer are hidden for ordinary players.
    await visitor.page(b"Combat Timer")
    visitor.hud.clear()
    await asyncio.sleep(0.7)
    if any(b"Combat: " in data for data in visitor.hud):
        raise RuntimeError("Combat countdown stayed visible after opting out")
    visitor.command("spawn")
    await visitor.expect(b"while in combat")


async def check(port, protocol, original, changed):
    host, visitor = Client("Host", protocol), Client("Visitor", protocol)
    async with asyncio.timeout(40):
        await asyncio.gather(host.connect(port), visitor.connect(port))
    try:
        for command, expected in [
            ("/moonbase:nethercoords -12 31 ne", "nether"),
            ("/moonbase settings clock of", "off"),
            ("/moonbase:moonbase settings sitting of", "off"),
            ("/alert countdown 30 green bar,c", "bar,chat"),
            ("/moonbase alert show 0 bl", "blue"),
            ("/moonbase:msg Visitor :sku", ":skull:"),
            ("/msg Visitor [pi", "[ping]"),
            ("/tell Visitor :sku", ":skull:"),
            ("/w Visitor [pi", "[ping]"),
            ("/me waves :sku", ":skull:"),
            ("/sendnote V", "Visitor"),
            ("/moonbase:sendnote Visitor Hi :sku", ":skull:"),
            ("/moonbase message Visitor [pi", "[ping]"),
        ]:
            await host.complete(command, expected)
        for label in ("moonbase:nethercoords", "source", "duration", "colour", "outputs", "message"):
            if text(label) not in host.command_tree:
                raise RuntimeError(f"Command tree missing {label!r}")
        print("PASS  Client command labels, argument suggestions and replacement ranges")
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
        await check_give(host, visitor)
        await settings_commands(host, visitor)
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
        visitor.command("moonbase:afk")
        await visitor.expect(b"You are AFK")
        visitor.chat("Back from AFK")
        await visitor.expect(b"no longer AFK")
        await host.expect(b"Back from AFK")
        print("PASS  Staff diagnostics, AFK and profile stats")
        if not host.pause_actions:
            raise RuntimeError("The configured pause dialog is missing from registry sync")
        host.command("moonbase settings")
        menu = await host.expect(b"moonbase:menu/open/homes")
        if b"tkMC Settings" not in menu or b"run_command" in menu or b"minecraft:item/ender_pearl" not in menu:
            raise RuntimeError("The command and pause menu should use the same native actions and title")
        if MENU_ACTION.findall(menu) != host.pause_actions:
            raise RuntimeError("The operator's settings command should match the pause menu buttons and order")
        if b"moonbase:menu/open/settings" not in menu or any(b"open/" + k in menu for k in (b"chat", b"gameplay")):
            raise RuntimeError("Expected one Settings button")
        if menu.find(b"moonbase:menu/open/sending") <= menu.index(b"moonbase:menu/open/settings") or b"Change Channel" not in menu:
            raise RuntimeError("Missing Change Channel shortcut after Settings")
        host.click("moonbase:menu/open/sending")
        await host.page(b"Send Messages to")
        host.click(host.back)
        await host.expect(b"moonbase:menu/open/sending")
        await open_settings(host, b"Chat Settings")
        await host.page(b"Private Messages")
        host.click(host.back)
        await host.page(b"Chat Settings")
        host.click(host.back)
        menu = await host.expect(b"moonbase:menu/open/groups")
        if MENU_ACTION.findall(menu) != host.pause_actions:
            raise RuntimeError("Back from Chat Settings should restore the operator's pause menu buttons and order")
        await open_settings(host, b"Gameplay Settings")
        gameplay = await host.page(b"Automatic AFK Detection")
        host.click(gameplay[1])
        gameplay = await host.page(b"OFF")
        host.click(gameplay[3])
        gameplay = await host.page(b"Private Death Coordinates")
        host.click(gameplay[4])
        gameplay = await host.page(b"Power Tools")
        host.click(gameplay[4])
        await host.page(b"Power Tools")
        async def equip():
            host.command("minecraft:item replace entity @s weapon.offhand with minecraft:iron_pickaxe[damage=200]")

        await gameplay_menu(host, visitor, equip)
        host.click("moonbase:menu/open/leaders")
        board = await host.page(b"View Rankings")
        require_heads(host)
        if b"minecraft:number_range" in host.current_page or b"Players per Page" in host.current_page:
            raise RuntimeError("Leaderboard page size should be fixed")
        host.click(board[0], period="-today")
        await host.page(b"View Rankings")
        host.click("moonbase:menu/open/stats")
        stats = await host.page(b"Look Up Player")
        require_heads(host, 2)
        host.click(stats[0], name="Visitor")
        await host.page(b"Visitor")
        host.click("moonbase:menu/open/homes")
        homes = await host.page(b"Teleport to Bed")
        host.click(homes[-1])
        await host.expect(b"Your bed is either unset, missing or blocked")
        host.command("minecraft:spawnpoint @s ~ ~ ~")
        await host.expect(b"commands.spawnpoint.success")
        host.click("moonbase:menu/open/homes")
        homes = await host.page(b"Teleport to Bed")
        host.click(homes[-1])
        await host.expect(b"Teleported you to your bed")
        print("PASS  Homes bed shortcut with missing and set respawn points")
        host.click("moonbase:menu/open/homes")
        homes = await host.page(b"New Home")
        host.click(homes[0])
        create = await host.page(b"Home Name")
        host.click(create[0], name="cabin")
        confirm = await host.page(b"Save Home")
        host.click(confirm[0])
        await host.expect(b"cabin")
        host.click("moonbase:menu/open/homes")
        homes = await host.page(b"New Home")
        host.click(homes[1])
        create = await host.page(b"Home Name")
        host.click(create[0], name="cabin")
        await host.page(b"Replace Home")
        await teleport_menu(host, visitor, summon=True)
        await open_settings(host, b"Teleport Settings")
        travel = await host.page(b"Confirm before Teleporting")
        if len(travel) != 5 or b"Never auto-accept /tpahere" not in host.current_page:
            raise RuntimeError("Unexpected teleport controls or missing confirmation hint")
        for index, state in [(1, b"Friends"), (2, b"Friends"), (2, b"Group"), (4, b"ON")]:
            host.click(travel[index])
            travel = await host.page(state)
        visitor.command("tpa Host")
        await visitor.expect(b"teleportation disabled")
        visitor.click("moonbase:menu/open/teleport")
        await visitor.page(b"Nobody is available")
        await friend_settings(host, visitor)
        await friends_menu(host, visitor)
        await message_friend(host, visitor)
        actions = await friend_actions(host)
        host.click(actions[1])
        await host.page(b"Confirm Teleport")
        host.click(host.back)
        await host.page(b"Ask to Teleport to Them")
        await teleport_menu(visitor, host, summon=False)
        actions = await friend_actions(visitor)
        visitor.click(actions[2])
        await visitor.expect(b"teleportation disabled")
        await open_settings(host, b"Teleport Settings")
        travel = await host.page(b"Confirm before Teleporting")
        for index in [1, 1, 1, 1, 2, 2, 2]:
            host.click(travel[index])
            travel = await host.page(b"Confirm before Teleporting")
        host.click("moonbase:menu/open/homes")
        homes = await host.page(b"New Home")
        host.click(homes[0])
        edit = await host.page(b"Rename")
        host.click(edit[0])
        confirm = await host.page(b"Confirm Teleport")
        host.click(confirm[0])
        await host.expect(b"cabin")
        host.command("moonbase settings text")
        await host.expect(b"/moonbase settings notifications")
        await group_menu(host, visitor)
        actions = await friend_actions(host)
        host.click(actions[-2])
        await host.page(b"ON")
        visitor.command("tpa Host")
        await host.expect(b"Automatically accepted")
        await visitor.expect(b"Teleported you to Host")
        visitor.command("tpahere Host")
        await host.expect(b"has requested that you teleport to them")
        host.command("tpdeny Visitor")
        await host.expect(b"request denied")
        await remove_friend(host, visitor)
        host.command("moonbase settings trusted")
        await host.expect("Auto-Accept Teleport Requests · 0".encode())
        print("PASS  Friend auto-accept only moves the requesting player")
        await password_menu(host, visitor, original, changed)
        await host.submit("group create Team ?", original)
        await host.expect(b"Created Team.")
        await host.complete("/channel gr", "group")
        await host.complete("/moonbase ch Te", "Team")
        host.command("group settings")
        await host.expect(b"/group password")
        await host.submit("group password", changed)
        await host.expect(b"Updated Team access to password")
        await visitor.submit("group join Team ?", changed)
        await visitor.expect(b"Joined Team.")
        host.command("group sethome meeting")
        await host.expect(b"meeting")
        host.command("group home meeting")
        confirm = await host.page(b"Confirm Teleport")
        host.click(confirm[0])
        await host.expect(b"Teleported to group home")
        await open_settings(host, b"Teleport Settings")
        travel = await host.page(b"Confirm before Teleporting")
        host.click(travel[4])
        await host.page(b"OFF")
        print("PASS  Native settings, home confirmations and group password dialog")

        host.command("vanish on")
        await host.expect(b"invisible")
        visitor.click("moonbase:menu/open/teleport")
        await visitor.page(b"Nobody is available")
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
        await seats_refill_and_alerts(host, visitor)
        await sign_edit(host)
        await combat_logout(host, visitor)
    finally:
        await visitor.close()
    try:
        await host.expect(b"left")
        host.command('minecraft:execute if entity @e[type=item,nbt={Item:{id:"minecraft:emerald"}}] '
                     'run tellraw @s "combat drop"')
        await host.expect(b"combat drop")
        print("PASS  PvP countdown for both players, hidden timer and combat logout drop")
        host.command(remove[1:].decode())
        await host.expect("Auto-Accept Teleport Requests · 0".encode())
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
    (config / "config.yml").write_text("utilities:\n  sit-blocks: [stairs, slabs, carpets, snow, soul_sand, oak_fence]\n"
                                       "  settings-menu:\n    title: tkMC Settings\n  teleport:\n    request-cooldown-seconds: 0\n"
                                       "  mail:\n    send-cooldown-seconds: 0\n"
                                       "command-aliases:\n  sendnote:\n    usage: '<player> <text...>'\n"
                                       "    run: 'msg <player> <text>'\n")
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    whitelist = []
    for name in ("Host", "Visitor", "PostA", "PostB"):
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
            # Keep hard difficulty for the lightning checks. Slimes can kill idle clients in this flat world.
            server.stdin.write(b"minecraft:gamerule minecraft:spawn_mobs false\n")
            await server.stdin.drain()
            await check(port, protocol, original, changed)
            await offline_friend(port, protocol)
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
