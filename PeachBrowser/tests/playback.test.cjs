// Run with node --test tests/playback.test.cjs. No network, device or npm packages.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');

function bundle(name) {
    const read = dir => fs.readFileSync(path.join(__dirname, '../app', dir, name + '.bundle.js'), 'utf8');
    const android = read('androidApp/src/main/assets');
    assert.equal(android, read('iosApp/iosApp'));
    return android;
}

function page(hostname, enabled = true) {
    const listeners = {}, media = [], states = [], timers = new Set();
    const frames = [];
    const observers = [];
    const listen = (type, fn) => (listeners[type] ??= []).push(fn);
    const emit = (type, target) => listeners[type]?.forEach(fn => fn({ target, isTrusted: true }));
    class Document {
        get hidden() { return true; }
        get visibilityState() { return 'hidden'; }
        addEventListener(...args) { listen(...args); }
        querySelectorAll(selector) { return selector === 'iframe' ? frames : media; }
        createElement() { return {}; }
        getElementById() { return this.player; }
        head = { appendChild: style => { this.css = style.textContent; } };
    }
    const document = new Document();
    const context = vm.createContext({
        document, Document, navigator: {}, performance: { now: () => 5000 },
        location: { hostname, href: 'https://' + hostname + '/watch' },
        addEventListener: listen, setTimeout: fn => { timers.add(fn); return fn; },
        clearTimeout: fn => timers.delete(fn),
        PeachNativeBridge: { isShieldActive: () => enabled, onMediaStateChanged: value => states.push(value) },
        Response: class {
            url = 'https://' + hostname + '/youtubei/v1/player?x=1';
            json() { return Promise.resolve({ adSlots: [1], videoDetails: { title: 'Original' } }); }
        },
        XMLHttpRequest: class {
            responseType = 'json';
            responseURL = '/youtubei/v1/player';
            get response() { return { adPlacements: [1], streamingData: { serverAbrStreamingUrl: 'abr' } }; }
        },
        MutationObserver: class {
            constructor(fn) { this.fn = fn; }
            observe() { observers.push(this.fn); }
            disconnect() {}
        },
        getComputedStyle: () => ({ visibility: 'visible' })
    });
    context.window = context.top = context;
    function element() {
        const el = {
            tagName: 'VIDEO', paused: true, muted: false, volume: 0.35,
            currentSrc: 'blob:video', isConnected: true, currentTime: 19, playbackRate: 1.25,
            readyState: 4, ended: false, playCount: 0,
            play() { this.playCount++; this.paused = false; emit('playing', this); return Promise.resolve(); },
            pause() { this.paused = true; emit('pause', this); }
        };
        media.push(el);
        return el;
    }
    const run = script => vm.runInContext(script, context);
    const load = name => run(bundle(name));
    const flush = () => { for (const fn of timers) fn(); timers.clear(); };
    return { context, run, load, states, element, document, emit, observers, flush, frames, listeners };
}

for (const host of ['m.youtube.com', 'music.youtube.com', 'www.youtube-nocookie.com']) {
    test(host + ' filters inline, serialized, fetch and XHR player data without deleting streams', async () => {
        const { load, context, run, document } = page(host);
        load('privacy_shield');
        context.ytInitialPlayerResponse = {
            adPlacements: [1], adSlots: [2], playerAds: [3], adBreakHeartbeatParams: 'ads',
            streamingData: { serverAbrStreamingUrl: 'abr' }, playbackTracking: { qoeUrl: 'ok' }
        };
        const data = context.ytInitialPlayerResponse;
        assert.equal(data.adPlacements.length + data.adSlots.length + data.playerAds.length, 0);
        assert.equal(data.adBreakHeartbeatParams, undefined);
        assert.equal(data.streamingData.serverAbrStreamingUrl, 'abr');
        assert.equal(data.playbackTracking.qoeUrl, 'ok');
        assert.equal(run(`JSON.parse('{"playerResponse":{"playerAds":[1]}}').playerResponse.playerAds.length`), 0);
        assert.equal((await run('new Response().json()')).adSlots.length, 0);
        assert.equal(run('new XMLHttpRequest().response.adPlacements.length'), 0);
        assert.doesNotMatch(document.css, /ad-showing|ad-interrupting|ytp-ad-module|skip-button|visibility:|opacity:/);
    });
}

test('no player patches on disabled shields or unrelated origins', () => {
    for (const p of [page('youtube.com', false), page('notyoutube.com')]) {
        p.load('privacy_shield');
        p.context.ytInitialPlayerResponse = { playerAds: [1] };
        assert.equal(p.context.ytInitialPlayerResponse.playerAds.length, 1);
        assert.equal(p.observers.length, 0);
    }
});

test('late skip button gets one click without modifying user controls or seeking', () => {
    const p = page('www.youtube.com');
    const video = p.element();
    let ad = false, clicks = 0;
    const button = { disabled: true, getAttribute: () => null, getClientRects: () => [1], click: () => clicks++ };
    p.document.player = { classList: { contains: () => ad }, querySelectorAll: () => [{ disabled: true }, button] };
    p.load('privacy_shield');
    ad = true;
    p.observers[0]();
    assert.equal(clicks, 0);
    button.disabled = false;
    p.observers[1]();
    p.observers[1]();
    assert.equal(clicks, 1);
    assert.deepEqual([video.currentTime, video.playbackRate, video.volume, video.muted], [19, 1.25, 0.35, false]);
});

for (const host of ['music.youtube.com', 'jiosaavn.com', 'gaana.com', 'open.spotify.com', 'unknown.example']) {
    test(host + ' keeps only active audio visible and resumes the interrupted element once', () => {
        const p = page(host);
        p.load('background_playback');
        p.load('media_detector');
        const control = p.context.__PEACH_MEDIA_CONTROL__;
        const idle = p.element(), playing = p.element();
        assert.equal(p.document.hidden, true);
        playing.play();
        assert.equal(p.document.hidden, false);
        assert.equal(control('interruptIfPaused'), false);
        control('interrupt');
        control('interrupt');
        assert.equal(playing.paused, true);
        control('resume');
        control('resume');
        assert.equal(playing.playCount, 2);
        assert.equal(idle.playCount, 0);
        assert.deepEqual(p.states, [true, false, true]);
        p.context.__PEACH_CONFIG__ = { bgPlayActive: false };
        assert.equal(p.document.hidden, true);
    });
}

test('native pause arriving before the interruption is recoverable, manual pause is respected', () => {
    const p = page('example.org');
    p.load('media_detector');
    const el = p.element();
    el.play();
    el.pause();
    const control = p.context.__PEACH_MEDIA_CONTROL__;
    assert.equal(control('interruptIfPaused'), true);
    control('resume');
    assert.equal(el.playCount, 2);
    p.emit('pointerdown', el);
    el.pause();
    assert.equal(control('interrupt'), false);
    p.flush();
    control('resume');
    assert.equal(el.playCount, 2);
});

test('cancel, explicit pause, changed source, closed page and muted preview never auto-resume', () => {
    for (const change of ['cancel', 'pause', 'source', 'pagehide', 'mute', 'ended']) {
        const p = page('example.org');
        p.load('media_detector');
        const el = p.element();
        const control = p.context.__PEACH_MEDIA_CONTROL__;
        el.play();
        control('interrupt');
        if (change === 'source') el.currentSrc = 'blob:new';
        else if (change === 'pagehide' || change === 'ended') p.emit(change, el);
        else if (change === 'mute') el.muted = true;
        else control(change);
        control('resume');
        assert.equal(el.playCount, 1, change);
    }
});

test('controls follow an embedded player without waking a paused top-level video', () => {
    const p = page('example.org');
    p.load('media_detector');
    const el = p.element();
    const forwarded = [];
    const child = { postMessage(message) { forwarded.push(message.peachMediaCommand); } };
    p.frames.push({ contentWindow: child });
    const report = value => p.listeners.message[0]({ isTrusted: true, source: child, data: { peachMediaPlaying: value } });
    report(true);
    p.context.__PEACH_MEDIA_CONTROL__('interrupt');
    report(false);
    p.context.__PEACH_MEDIA_CONTROL__('resume');
    assert.deepEqual(forwarded, ['interrupt', 'resume']);
    assert.deepEqual(p.states, [true, false]);
    assert.equal(el.playCount, 0);
});

test('buffering and muted autoplay do not arm interruption recovery', () => {
    const p = page('example.org');
    p.load('media_detector');
    const el = p.element();
    el.muted = true;
    el.play();
    assert.deepEqual(p.states, []);
    el.muted = false;
    p.emit('volumechange', el);
    el.readyState = 1;
    assert.equal(p.context.__PEACH_MEDIA_CONTROL__('interruptIfPaused'), false);
    assert.equal(el.paused, false);
});

const channel = fs.readFileSync(path.join(__dirname, '../app/androidApp/src/main/assets/media_channel.js'), 'utf8');

test('Android playback channel sends bounded metadata and playback state on HTTPS pages', () => {
    const p = page('radio.example');
    delete p.context.PeachNativeBridge;
    p.context.location.protocol = 'https:';
    p.document.title = 'T'.repeat(500);
    const events = [];
    p.context.PeachPlayback = { postMessage: data => events.push(JSON.parse(data)) };
    p.run(channel);
    p.load('media_detector');
    const track = p.element();
    track.play();
    track.pause();
    p.flush();
    assert.deepEqual(events.filter(e => !('title' in e)), [{ playing: true }, { playing: false }]);
    assert.deepEqual(events[0], { title: 'T'.repeat(160), artist: 'radio.example', playing: true });
});

test('Android playback channel is unavailable on insecure pages and in subframes', () => {
    for (const embedded of [false, true]) {
        const p = page('radio.example');
        delete p.context.PeachNativeBridge;
        p.context.PeachPlayback = { postMessage: () => assert.fail('Unexpected playback message') };
        p.context.location.protocol = embedded ? 'https:' : 'http:';
        if (embedded) p.context.top = {};
        p.run(channel);
        assert.equal(p.context.PeachNativeBridge, undefined);
    }
});
