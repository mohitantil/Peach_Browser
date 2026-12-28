// Run with node --test tests/*.test.cjs. Exercise the scripts actually shipped to both engines.
const { test } = require('node:test');
const assert = require('node:assert/strict');
const vm = require('node:vm');
const fs = require('node:fs');
const path = require('node:path');
const read = file => fs.readFileSync(path.join(__dirname, '..', 'app', file), 'utf8').replaceAll('\r\n', '\n');
const guard = read('shared/src/commonMain/kotlin/com/example/peachbrowser/webview/DocumentScripts.kt')
    .split('"""')[1];
const bundles = ['privacy_shield', 'farbling'].map(name => {
    const js = read('androidApp/src/main/assets/' + name + '.bundle.js');
    assert.equal(js, read('iosApp/iosApp/' + name + '.bundle.js'));
    return guard.replace('$script', () => js);
});

function documentAt(href) {
    class CanvasRenderingContext2D {
        getImageData() { return { data: new Uint8Array(32) }; }
    }
    const document = {
        createElement: () => ({}),
        head: { appendChild(style) { document.css = style.textContent; } }
    };
    const context = vm.createContext({ location: new URL(href), document, CanvasRenderingContext2D });
    context.window = context.top = context;
    for (const bundle of bundles) vm.runInContext(bundle, context);
    return context;
}

test('verification frames and empty documents retain native APIs', () => {
    for (const url of ['https://challenges.cloudflare.com/turnstile/v0/', 'about:srcdoc', 'about:blank',
        'https://www.google.com/recaptcha/api2/anchor', 'https://newassets.hcaptcha.com/']) {
        const context = documentAt(url);
        assert.equal(context.__PEACH_FARBLER_ACTIVE__, undefined);
        assert.equal(context.document.css, undefined);
    }
});

test('identity documents still filter ads, and lookalikes keep fingerprint protection', () => {
    const provider = documentAt('https://login.microsoftonline.com/common/authorize');
    assert.match(provider.document.css, /google_ads_iframe/);
    assert.equal(provider.__PEACH_FARBLER_ACTIVE__, undefined);
    for (const url of ['https://challenges.cloudflare.com.invalid/login', 'https://accounts.google.com:8080/',
        'https://ssc.gov.in.example/register', 'https://example.org/login?state=x&code=fake',
        'https://example.org/?next=https://challenges.cloudflare.com']) {
        const context = documentAt(url);
        assert.match(context.document.css, /google_ads_iframe/);
        assert.equal(context.__PEACH_FARBLER_ACTIVE__, true);
    }
});

test('only the verification canvas in a live form is spared, including late SPA forms', () => {
    const context = documentAt('https://exam.example/login');
    const ctx = new context.CanvasRenderingContext2D();
    const canvas = { width: 8, height: 1, isConnected: true, id: 'captcha', closest: () => null };
    ctx.canvas = canvas;
    const pixels = () => ctx.getImageData(0, 0, 8, 1).data.some(Boolean);
    assert.equal(pixels(), true);
    canvas.closest = selector => selector === 'form' && { querySelector: () => ({}) };
    assert.equal(pixels(), false);
    canvas.id = 'advertising';
    assert.equal(pixels(), true);
    canvas.id = 'captcha';
    canvas.isConnected = false;
    assert.equal(pixels(), true);
});
