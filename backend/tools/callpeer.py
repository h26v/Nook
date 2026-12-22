"""
Headless second phone for testing calls: signs in to the Nook server as another user, speaks the
`call.*` signaling over /ws and runs a real WebRTC peer (aiortc) that sends a test tone and color video.

  python callpeer.py answer <phone> <password> [seconds]      wait for a call, answer, hang up after N seconds
  python callpeer.py call <phone> <password> <conversationId> [video] [seconds]
  python callpeer.py group <phone> <password> <conversationId> [video] [seconds]
      start a group call, or join the one that is running there; leave after N seconds
  python callpeer.py group-answer <phone> <password> [seconds]
      wait for a group call to ring, join it, leave after N seconds
Run several at once (one account each) to fill a group call.
"""
import asyncio
import os
import fractions
import json
import math
import sys
import time
import uuid

import numpy as np
import requests
import websockets
from aiortc import RTCConfiguration, RTCIceServer, RTCPeerConnection, RTCSessionDescription
from aiortc.mediastreams import AudioStreamTrack, VideoStreamTrack
from aiortc.sdp import candidate_from_sdp
from av import AudioFrame, VideoFrame

# Server to use; set NOOK_SERVER for a deployed server.
BASE = os.environ.get("NOOK_SERVER", "http://localhost:8080").rstrip("/")
# Asking a STUN server takes seconds per connection and is only needed to reach phones on another network.
STUN = [] if "localhost" in BASE else [RTCIceServer("stun:stun.l.google.com:19302")]


class Tone(AudioStreamTrack):
    def __init__(self):
        super().__init__()
        self.t = 0

    async def recv(self):
        await asyncio.sleep(0.02)
        samples = 960
        x = (np.arange(self.t, self.t + samples) / 48000.0)
        data = (np.sin(2 * math.pi * 440 * x) * 8000).astype(np.int16).reshape(1, -1)
        frame = AudioFrame.from_ndarray(data, format="s16", layout="mono")
        frame.sample_rate = 48000
        frame.pts = self.t
        frame.time_base = fractions.Fraction(1, 48000)
        self.t += samples
        return frame


class Bars(VideoStreamTrack):
    async def recv(self):
        pts, time_base = await self.next_timestamp()
        img = np.zeros((480, 640, 3), np.uint8)
        shift = int(time.time() * 60) % 640
        for i, color in enumerate([(255, 90, 40), (40, 90, 200), (240, 230, 200), (60, 160, 120)]):
            img[:, (i * 160 + shift) % 640:(i * 160 + shift) % 640 + 160] = color
        frame = VideoFrame.from_ndarray(img, format="rgb24")
        frame.pts, frame.time_base = pts, time_base
        return frame


def log(*a):
    print(time.strftime("%H:%M:%S"), *a, flush=True)


async def run(mode, phone, password, conv=None, video=True, seconds=15):
    token = requests.post(f"{BASE}/auth/signin", json={"phone": phone, "password": password}).json()["accessToken"]
    pc = RTCPeerConnection(RTCConfiguration(STUN))
    received = {"audio": 0, "video": 0}
    connected = asyncio.Event()
    done = asyncio.Event()

    @pc.on("connectionstatechange")
    async def on_state():
        log("peer connection:", pc.connectionState)
        if pc.connectionState == "connected":
            connected.set()
        if pc.connectionState in ("failed", "closed"):
            done.set()

    @pc.on("track")
    def on_track(track):
        log("receiving", track.kind, "from the phone")

        async def drain():
            while True:
                try:
                    await track.recv()
                    received[track.kind] += 1
                except Exception:
                    return
        asyncio.ensure_future(drain())

    async with websockets.connect(BASE.replace("http", "ws", 1) + f"/ws?token={token}") as ws:
        async def send(type_, data):
            await ws.send(json.dumps({"type": type_, "data": data}))

        call_id = None
        if mode == "call":
            call_id = str(uuid.uuid4())
            pc.addTrack(Tone())
            if video:
                pc.addTrack(Bars())
            await pc.setLocalDescription(await pc.createOffer())
            await send("call.offer", {"callId": call_id, "conversationId": conv, "video": video, "sdp": pc.localDescription.sdp})
            log("calling", conv, "video" if video else "voice")

        async def reader():
            nonlocal call_id
            async for raw in ws:
                frame = json.loads(raw)
                t, d = frame["type"], frame["data"]
                if t == "call.offer" and mode == "answer" and call_id is None:
                    call_id = d["callId"]
                    log("incoming call from", d.get("fromUserId"), "video" if d["video"] else "voice")
                    pc.addTrack(Tone())
                    if d["video"]:
                        pc.addTrack(Bars())
                    await pc.setRemoteDescription(RTCSessionDescription(d["sdp"], "offer"))
                    await pc.setLocalDescription(await pc.createAnswer())
                    await send("call.answer", {"callId": call_id, "conversationId": d["conversationId"], "video": d["video"], "sdp": pc.localDescription.sdp})
                    log("answered")
                elif t == "call.answer" and d["callId"] == call_id:
                    log("phone answered")
                    await pc.setRemoteDescription(RTCSessionDescription(d["sdp"], "answer"))
                elif t == "call.ice" and d["callId"] == call_id:
                    c = d["candidate"]
                    if c["candidate"]:
                        cand = candidate_from_sdp(c["candidate"].split(":", 1)[1])
                        cand.sdpMid, cand.sdpMLineIndex = c["sdpMid"], c["sdpMLineIndex"]
                        await pc.addIceCandidate(cand)
                elif t == "call.end" and d["callId"] == call_id:
                    log("phone ended the call:", d["reason"])
                    done.set()

        task = asyncio.ensure_future(reader())
        try:
            await asyncio.wait_for(connected.wait(), 60)
            log("CONNECTED")
            try:
                await asyncio.wait_for(done.wait(), seconds)
            except asyncio.TimeoutError:
                log("hanging up after", seconds, "s")
                await send("call.end", {"callId": call_id, "reason": "hangup"})
        except asyncio.TimeoutError:
            log("never connected")
            if call_id:
                await send("call.end", {"callId": call_id, "reason": "cancelled"})
        log("frames received from the phone:", received)
        task.cancel()
        await pc.close()


class Group:
    """One participant of a group call: a separate peer connection to every other participant."""

    def __init__(self, send, video):
        self.send, self.video = send, video
        self.call_id = self.conv = None
        self.peers = {}
        self.received = {}
        self.locks = {}

    def handle(self, t, d):
        """Signals of one person are applied in order, but nobody waits for anybody else's connection."""
        async def run(user, coro):
            async with self.locks.setdefault(user, asyncio.Lock()):
                await coro

        def task(user, coro):
            asyncio.ensure_future(run(user, coro)).add_done_callback(lambda f: f.exception() and log(user[:8], "error:", repr(f.exception())))

        if t == "call.participants":
            self.call_id, self.video = d["callId"], d["video"]
            log("in the call with", [u[:8] for u in d["userIds"]] or "nobody yet")
            for other in d["userIds"]:
                task(other, self.offer(other))
        else:
            task(d.get("fromUserId") or d["userId"], self.on_frame(t, d))

    async def offer(self, user):
        pc = self.new_peer(user)
        await pc.setLocalDescription(await pc.createOffer())
        await self.describe("offer", user, pc)

    def new_peer(self, user):
        pc = RTCPeerConnection(RTCConfiguration(STUN))
        old, self.peers[user] = self.peers.get(user), pc
        if old:
            asyncio.ensure_future(old.close())
        self.received.setdefault(user, {"audio": 0, "video": 0})
        pc.addTrack(Tone())
        if self.video:
            pc.addTrack(Bars())

        @pc.on("connectionstatechange")
        def on_state():
            log(user[:8], pc.connectionState)

        @pc.on("track")
        def on_track(track):
            async def drain():
                while True:
                    try:
                        await track.recv()
                        self.received[user][track.kind] += 1
                    except Exception:
                        return
            asyncio.ensure_future(drain())
        return pc

    async def describe(self, kind, user, pc):
        await self.send(f"call.{kind}", {"callId": self.call_id, "conversationId": self.conv, "video": self.video,
                                         "sdp": pc.localDescription.sdp, "toUserId": user})

    async def on_frame(self, t, d):
        user = d.get("fromUserId")
        if t == "call.joined":
            log(d["userId"][:8], "joined")
        elif t == "call.left":
            log(d["userId"][:8], "left")
            pc = self.peers.pop(d["userId"], None)
            if pc:
                await pc.close()
        elif t == "call.offer" and d.get("toUserId"):
            pc = self.new_peer(user)
            await pc.setRemoteDescription(RTCSessionDescription(d["sdp"], "offer"))
            await pc.setLocalDescription(await pc.createAnswer())
            await self.describe("answer", user, pc)
        elif t == "call.answer" and user in self.peers:
            await self.peers[user].setRemoteDescription(RTCSessionDescription(d["sdp"], "answer"))
        elif t == "call.ice" and user in self.peers and d["candidate"]["candidate"]:
            c = d["candidate"]
            cand = candidate_from_sdp(c["candidate"].split(":", 1)[1])
            cand.sdpMid, cand.sdpMLineIndex = c["sdpMid"], c["sdpMLineIndex"]
            await self.peers[user].addIceCandidate(cand)


async def run_group(phone, password, conv=None, video=True, seconds=15):
    token = requests.post(f"{BASE}/auth/signin", json={"phone": phone, "password": password}).json()["accessToken"]
    async with websockets.connect(BASE.replace("http", "ws", 1) + f"/ws?token={token}") as ws:
        async def send(type_, data):
            await ws.send(json.dumps({"type": type_, "data": data}))

        group = Group(send, video)
        in_call, done = asyncio.Event(), asyncio.Event()

        async def join(call_id, conv_id):
            group.call_id, group.conv = call_id, conv_id
            await send("call.join", {"callId": call_id, "conversationId": conv_id, "video": group.video})

        async def reader():
            async for raw in ws:
                frame = json.loads(raw)
                t, d = frame["type"], frame["data"]
                if not t.startswith("call."):
                    continue
                if t == "call.ring" and conv is None and group.call_id is None:
                    log("group call from", d["fromUserId"][:8], "video" if d["video"] else "voice")
                    group.video = d["video"]
                    await join(d["callId"], d["conversationId"])
                elif t == "call.end" and d["callId"] == group.call_id:
                    log("the call ended:", d["reason"])
                    done.set()
                elif t == "call.participants" or d.get("callId") == group.call_id:
                    group.handle(t, d)
                    if t == "call.participants":
                        in_call.set()

        task = asyncio.ensure_future(reader())
        if conv:
            await join(str(uuid.uuid4()), conv)
        waiting = asyncio.ensure_future(done.wait())
        await asyncio.wait([asyncio.ensure_future(in_call.wait()), waiting], timeout=60, return_when=asyncio.FIRST_COMPLETED)
        await asyncio.wait([waiting], timeout=seconds if in_call.is_set() else 0)
        if in_call.is_set() and not done.is_set():
            log("leaving")
            await send("call.leave", {"callId": group.call_id})
        for user, frames in group.received.items():
            log("frames received from", user[:8], frames)
        if task.done() and not task.cancelled() and task.exception():
            raise task.exception()
        task.cancel()
        await asyncio.gather(*(pc.close() for pc in group.peers.values()))


if __name__ == "__main__":
    mode = sys.argv[1]
    if mode == "group":
        asyncio.run(run_group(sys.argv[2], sys.argv[3], sys.argv[4], video=(sys.argv[5] == "video") if len(sys.argv) > 5 else True,
                              seconds=int(sys.argv[6]) if len(sys.argv) > 6 else 15))
    elif mode == "group-answer":
        asyncio.run(run_group(sys.argv[2], sys.argv[3], seconds=int(sys.argv[4]) if len(sys.argv) > 4 else 15))
    elif mode == "answer":
        asyncio.run(run("answer", sys.argv[2], sys.argv[3], seconds=int(sys.argv[4]) if len(sys.argv) > 4 else 15))
    else:
        asyncio.run(run("call", sys.argv[2], sys.argv[3], sys.argv[4], video=(sys.argv[5] == "video") if len(sys.argv) > 5 else True,
                        seconds=int(sys.argv[6]) if len(sys.argv) > 6 else 15))
