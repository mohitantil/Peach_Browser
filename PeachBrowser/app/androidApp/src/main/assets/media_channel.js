// Adapt the shared media detector to a one-way channel. No Java objects are exposed.
(() => {
    if (window !== window.top || location.protocol !== 'https:' || !window.PeachPlayback) return;
    window.PeachNativeBridge = {
        onMediaMetadataUpdated(title, artist, _artwork, playing) {
            window.PeachPlayback.postMessage(JSON.stringify({ title, artist, playing }));
        },
        onMediaStateChanged(playing) {
            window.PeachPlayback.postMessage(JSON.stringify({ playing }));
        }
    };
})();
