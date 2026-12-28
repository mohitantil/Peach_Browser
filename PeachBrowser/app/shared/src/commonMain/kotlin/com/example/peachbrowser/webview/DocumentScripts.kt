package com.example.peachbrowser.webview

/** Leave provider verification frames and their empty bootstrap documents unmodified.
 * This controls Peach's own script injection only. Native network/cookie rules still apply.
 */
internal fun protectedDocumentScript(script: String): String = """
    (() => {
        if (location.protocol === 'about:' ||
            location.origin === 'https://challenges.cloudflare.com' ||
            location.origin === 'https://newassets.hcaptcha.com' ||
            ((location.origin === 'https://www.google.com' || location.origin === 'https://www.recaptcha.net') &&
                location.pathname.startsWith('/recaptcha/'))) return;
        $script
    })();
""".trimIndent()
