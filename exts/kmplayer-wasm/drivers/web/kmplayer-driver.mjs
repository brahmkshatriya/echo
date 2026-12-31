// Thin Web ES module driver for universal kmplayer.ewasm (HTML5 Audio/Video).
let nextDeckId = 1;
const decks = new Map();

function createDeck(args) {
  const deckId = `web-deck-${nextDeckId++}`;
  const el = document.createElement(args.audioOnly === true ? 'audio' : 'video');
  el.preload = 'auto';
  const entry = {
    el,
    events: [],
    status: 'Idle',
    uri: null,
    errorMessage: null,
    volume: 100.0,
    playWhenReady: false,
    analyzerActive: false,
    usingCrossOrigin: false,
    corsFallbackAttempted: false,
    stopping: false,
  };
  el.addEventListener('loadedmetadata', () => {
    if (entry.stopping || !entry.uri) return;
    entry.status = 'Ready';
    entry.events.push(['dev.brahmkshatriya.echo.models.EchoPlayerDeckEvent.MediaLoaded', {}]);
  });
  el.addEventListener('ended', () => {
    if (entry.stopping) return;
    entry.status = 'Ended';
    entry.events.push(['dev.brahmkshatriya.echo.models.EchoPlayerDeckEvent.MediaEnded', {}]);
  });
  el.addEventListener('error', () => {
    if (entry.stopping || !el.getAttribute('src') || entry.status === 'Idle') {
      return;
    }
    if (entry.usingCrossOrigin && !entry.corsFallbackAttempted && entry.uri) {
      entry.corsFallbackAttempted = true;
      entry.usingCrossOrigin = false;
      el.removeAttribute('crossorigin');
      el.src = entry.uri;
      el.load();
      if (entry.playWhenReady) {
        el.play().catch((err) => {
          if (err?.name !== 'AbortError') {
            entry.playWhenReady = false;
          }
        });
      }
      return;
    }
    entry.status = 'Error';
    entry.playWhenReady = false;
    entry.errorMessage = el.error?.message || 'HTML media playback error';
    entry.events.push([
      'dev.brahmkshatriya.echo.models.EchoPlayerDeckEvent.Error',
      {
        code: 'html-media-error',
        message: entry.errorMessage,
      },
    ]);
  });
  decks.set(deckId, entry);
  return {
    deckId,
    capabilities: {
      audio: true,
      video: false,
      hls: el.canPlayType('application/vnd.apple.mpegurl') !== '',
      dash: false,
      rawByteStream: false,
      customHeaders: false,
      maxVolume: 100.0,
      prefersLargeAnalyzerFft: true,
    },
  };
}

function requireDeck(deckId) {
  const deck = decks.get(deckId);
  if (!deck) throw new Error(`Unknown web KMPlayer deck '${deckId}'`);
  return deck;
}

export async function call(method, rawPayload) {
  const payload =
    typeof rawPayload === 'string'
      ? rawPayload.trim()
        ? JSON.parse(rawPayload)
        : {}
      : rawPayload && typeof rawPayload === 'object'
        ? rawPayload
        : {};
  const resolvedMethod =
    method.startsWith('__player.') && method !== '__player.pollState'
      ? method.slice('__player.'.length)
      : method;
  switch (resolvedMethod) {
    case 'info':
      return {
        backend: 'HtmlMedia',
        platform: 'web',
        supportsAudioOffload: false,
        supportsVideoShm: false,
        activeDecks: decks.size,
      };
    case 'cacheStats':
      return { supported: false, fileCount: 0, totalBytes: 0 };
    case 'clearCache':
      return { supported: false, deletedFiles: 0, freedBytes: 0 };
    case 'createDeck':
      return createDeck(payload);
    case 'load': {
      const deck = requireDeck(payload.deckId);
      const uri = payload.uriOverride || payload.source?.uri;
      if (!uri) throw new Error('Missing media URI');
      deck.stopping = false;
      deck.uri = uri;
      deck.status = 'Opening';
      deck.errorMessage = null;
      deck.corsFallbackAttempted = false;
      deck.playWhenReady = Boolean(payload.playWhenReady);
      if (deck.analyzerActive) {
        deck.el.crossOrigin = 'anonymous';
        deck.usingCrossOrigin = true;
      } else {
        deck.el.removeAttribute('crossorigin');
        deck.usingCrossOrigin = false;
      }
      deck.el.src = uri;
      deck.el.load();
      if (deck.playWhenReady) {
        try {
          await deck.el.play();
        } catch (err) {
          if (err?.name !== 'AbortError') {
            deck.playWhenReady = false;
            deck.errorMessage = err?.message || String(err);
            throw err;
          }
        }
      }
      return { ok: true };
    }
    case 'play': {
      const deck = requireDeck(payload.deckId);
      deck.stopping = false;
      deck.playWhenReady = true;
      try {
        await deck.el.play();
      } catch (err) {
        deck.playWhenReady = false;
        throw err;
      }
      return { ok: true };
    }
    case 'pause': {
      const deck = requireDeck(payload.deckId);
      deck.playWhenReady = false;
      deck.el.pause();
      return { ok: true };
    }
    case 'stop': {
      const deck = requireDeck(payload.deckId);
      deck.stopping = true;
      deck.playWhenReady = false;
      deck.uri = null;
      deck.errorMessage = null;
      deck.status = 'Idle';
      deck.events.length = 0;
      deck.el.pause();
      deck.el.removeAttribute('src');
      deck.el.load();
      return { ok: true };
    }
    case 'seekTo': {
      const deck = requireDeck(payload.deckId);
      deck.el.currentTime = Math.max(0, (payload.positionMs || 0) / 1000);
      return { ok: true };
    }
    case 'setVolume': {
      const deck = requireDeck(payload.deckId);
      deck.volume = payload.volume ?? 100;
      deck.el.volume = Math.max(0, Math.min(1, deck.volume / 100));
      return { ok: true };
    }
    case 'setMuted': {
      const deck = requireDeck(payload.deckId);
      deck.el.muted = Boolean(payload.muted);
      return { ok: true };
    }
    case 'setSpeed': {
      const deck = requireDeck(payload.deckId);
      deck.el.playbackRate = payload.speed || 1.0;
      return { ok: true };
    }
    case 'setAudioOutput':
      return { ok: true };
    case 'setAudioAnalyzer': {
      const deck = requireDeck(payload.deckId);
      deck.analyzerActive = Boolean(payload.active);
      if (!deck.analyzerActive && deck.usingCrossOrigin) {
        deck.usingCrossOrigin = false;
        deck.el.removeAttribute('crossorigin');
      }
      return { ok: false };
    }
    case 'pollAudioAnalyzer':
      return null;
    case 'closeDeck': {
      const deck = decks.get(payload.deckId);
      if (deck) {
        deck.stopping = true;
        deck.el.pause();
        deck.el.removeAttribute('src');
        decks.delete(payload.deckId);
      }
      return { ok: true };
    }
    case '__player.pollState': {
      const deck = requireDeck(payload.deckId);
      const el = deck.el;
      const durationMs = Number.isFinite(el.duration) ? Math.round(el.duration * 1000) : null;
      const positionMs = Number.isFinite(el.currentTime) ? Math.round(el.currentTime * 1000) : 0;
      let bufferedPositionMs = null;
      if (el.buffered && el.buffered.length > 0) {
        bufferedPositionMs = Math.round(el.buffered.end(el.buffered.length - 1) * 1000);
      }
      const events = deck.events.splice(0, deck.events.length);
      return {
        state: {
          status: deck.status,
          playWhenReady: !el.paused && deck.playWhenReady,
          isBuffering:
            el.readyState < 3 &&
            deck.status !== 'Idle' &&
            deck.status !== 'Ended' &&
            deck.status !== 'Error',
          positionMs,
          bufferedPositionMs,
          durationMs,
          volume: deck.volume,
          muted: el.muted,
          speed: el.playbackRate,
          seekable: Boolean(el.seekable && el.seekable.length > 0),
          uri: deck.uri,
          isLive: durationMs === null && deck.status === 'Ready',
          errorMessage: deck.errorMessage,
        },
        events,
      };
    }
    default:
      throw new Error(`Unsupported web kmplayer-driver method '${method}'`);
  }
}

export function close() {
  for (const deck of decks.values()) {
    deck.stopping = true;
    deck.el.pause();
    deck.el.removeAttribute('src');
  }
  decks.clear();
}
