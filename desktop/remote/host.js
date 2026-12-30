// Runs in a hidden window: answers the phone's WebRTC offer with the PC's screen, and passes what
// arrives on the input channel to the main process. One phone controls the PC at a time; a new
// connection takes over only once it has actually connected (so it has proved it holds the keys).
let active = null; // {pc, stream}
const waiting = new Set(); // every open session, connected or not

function close(session) {
  if (!session) return;
  waiting.delete(session);
  session.stream.getTracks().forEach((t) => t.stop());
  session.pc.close();
  if (active === session) {
    active = null;
    window.host.state(false);
  }
}

const gathered = (pc) => new Promise((resolve) => {
  if (pc.iceGatheringState === 'complete') return resolve();
  const done = () => { if (pc.iceGatheringState === 'complete') resolve(); };
  pc.addEventListener('icegatheringstatechange', done);
  setTimeout(resolve, 3000);
});

async function capture(sourceId) {
  const stream = await navigator.mediaDevices.getUserMedia({
    audio: false,
    video: { mandatory: { chromeMediaSource: 'desktop', chromeMediaSourceId: sourceId, maxFrameRate: 30, maxWidth: 2560, maxHeight: 1440 } },
  });
  stream.getVideoTracks()[0].contentHint = 'detail'; // keep text sharp
  return stream;
}

/** Tells the phone which monitor it is looking at. */
function label(session) {
  if (session.channel && session.channel.readyState === 'open') {
    session.channel.send(JSON.stringify({ t: 'screen', n: session.view.n, of: session.view.of }));
  }
}

window.host.onField((on) => {
  if (active && active.channel && active.channel.readyState === 'open') active.channel.send(JSON.stringify({ t: 'field', on }));
});

// What the PC has to say to the remote pad (now playing, audio device).
window.host.onTell((msg) => {
  if (active && active.channel && active.channel.readyState === 'open') active.channel.send(JSON.stringify(msg));
});

// The phone asked for another monitor: swap the picture without setting the connection up again.
let switching = Promise.resolve();
window.host.onScreen((view) => {
  switching = switching.then(async () => {
    const session = active;
    if (!session) return;
    const stream = await capture(view.sourceId);
    if (active !== session) return stream.getTracks().forEach((t) => t.stop());
    await session.sender.replaceTrack(stream.getVideoTracks()[0]);
    session.stream.getTracks().forEach((t) => t.stop());
    session.stream = stream;
    session.view = view;
    label(session);
  }).catch((e) => console.error('screen', e));
});

// iceServers: none on the LAN; STUN and TURN for a phone coming in over the internet.
async function answer(sdp, view, iceServers) {
  const stream = await capture(view.sourceId);
  const pc = new RTCPeerConnection({ iceServers: iceServers || [] });
  const session = { pc, stream, view };
  waiting.add(session);
  let timer = null;

  pc.ondatachannel = ({ channel }) => {
    session.channel = channel;
    channel.onopen = () => label(session);
    label(session);
    channel.onmessage = (e) => {
      if (active !== session || typeof e.data !== 'string' || e.data.length > 4096) return;
      try { window.host.input(JSON.parse(e.data)); } catch { /* ignore junk */ }
    };
  };
  pc.onconnectionstatechange = () => {
    clearTimeout(timer);
    if (pc.connectionState === 'connected') {
      if (active !== session) {
        const old = active;
        active = session;
        close(old);
      }
      window.host.state(true);
    } else if (pc.connectionState === 'disconnected') {
      timer = setTimeout(() => close(session), 6000); // Wi-Fi blips often recover
    } else if (pc.connectionState === 'failed' || pc.connectionState === 'closed') {
      close(session);
    }
  };

  try {
    await pc.setRemoteDescription({ type: 'offer', sdp });
    const sender = session.sender = pc.addTrack(stream.getVideoTracks()[0], stream);
    await pc.setLocalDescription(await pc.createAnswer());
    await gathered(pc);
    const params = sender.getParameters();
    if (params.encodings && params.encodings.length) {
      params.encodings[0].maxBitrate = 12_000_000;
      await sender.setParameters(params).catch(() => {});
    }
  } catch (e) {
    close(session);
    throw e;
  }
  setTimeout(() => { if (pc.connectionState !== 'connected') close(session); }, 30000);
  return pc.localDescription.sdp;
}

window.host.onOffer((id, sdp, view, iceServers) => {
  answer(sdp, view, iceServers).then(
    (a) => window.host.answer(id, a, null),
    (e) => window.host.answer(id, null, String((e && e.message) || e)),
  );
});
// Also the ones still connecting: a phone just removed must not slip in a moment later.
window.host.onDrop(() => [...waiting].forEach(close));
