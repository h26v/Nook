"""
Headless second phone for testing calls: signs in to the Nook server as another user, speaks the
`call.*` signaling over /ws and runs a real WebRTC peer (aiortc) that sends a test tone and color video.

  python callpeer.py answer <phone> <password> [seconds]      wait for a call, answer, hang up after N seconds
  python callpeer.py call <phone> <password> <conversationId> [video] [seconds]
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
    pc = RTCPeerConnection(RTCConfiguration([RTCIceServer("stun:stun.l.google.com:19302")]))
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


if __name__ == "__main__":
    mode = sys.argv[1]
    if mode == "answer":
        asyncio.run(run("answer", sys.argv[2], sys.argv[3], seconds=int(sys.argv[4]) if len(sys.argv) > 4 else 15))
    else:
        asyncio.run(run("call", sys.argv[2], sys.argv[3], sys.argv[4], video=(sys.argv[5] == "video") if len(sys.argv) > 5 else True,
                        seconds=int(sys.argv[6]) if len(sys.argv) > 6 else 15))
