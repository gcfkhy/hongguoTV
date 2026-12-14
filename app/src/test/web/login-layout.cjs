// SPDX-License-Identifier: GPL-3.0-only
// Local fixtures only. Check the whole viewport, never interact with a real login.
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright-core');

const script = fs.readFileSync(path.join(__dirname, '../../main/web/desktop-viewport.js'), 'utf8');
const sizes = [[360, 530], [360, 350], [692, 196], [320, 495], [412, 670], [980, 520], [820, 1040]];

function visible() {
    const viewport = window.visualViewport;
    const site = document.querySelector('.pc-login-dialog-test');
    const frame = document.querySelector('iframe');
    const width = viewport.width;
    const height = viewport.height;
    const fits = node => {
        const rect = node.getBoundingClientRect();
        return rect.left >= -1 && rect.top >= -1 && rect.right <= width + 1 && rect.bottom <= height + 1 &&
            Math.abs((rect.left + rect.right - width) / 2) < 2 &&
            Math.abs((rect.top + rect.bottom - height) / 2) < 2;
    };
    return width >= 1279 && height >= 519 && fits(site) && fits(frame) &&
        document.elementFromPoint(width / 2, height / 2) === frame;
}

async function run() {
    const browser = await chromium.launch({ executablePath: process.env.CHROME_PATH, headless: true });
    try {
        const page = await browser.newPage({ isMobile: true, hasTouch: true, viewport: { width: 360, height: 530 } });
        const errors = [];
        page.on('pageerror', error => errors.push(error.message));
        await page.setContent(`
            <meta name="viewport" content="width=1280,initial-scale=1">
            <style>
                body { margin:0; min-width:1280px }
                .pc-login-dialog-test, iframe {
                    position:fixed; left:50%; top:50%; transform:translate(-50%, -50%);
                }
                .pc-login-dialog-test { width:800px; height:488px }
                iframe { width:384px; height:392px; border:none }
            </style>
            <div class="pc-login-dialog-test">
                <input autocomplete="off">
                <div class="web-login-mobile-code__code-input-wrapper"><input id="code"></div>
            </div>
            <iframe title="Mock dialog" src="about:blank"></iframe>
        `);
        const before = await page.locator('body').innerHTML();
        await page.evaluate(script);
        for (const [width, height] of sizes) {
            await page.setViewportSize({ width, height });
            await page.evaluate(script);
            await page.waitForFunction(visible, null, { timeout: 3000 });
            await page.evaluate(() => document.querySelector('input').focus());
            await page.waitForFunction(visible, null, { timeout: 3000 });
            await page.evaluate(() => document.querySelector('input').blur());
            await page.waitForFunction(() =>
                document.querySelector('meta[name="viewport"]').content.includes('maximum-scale=5,'),
                null, { timeout: 3000 });
            assert.ok(await page.evaluate(visible), 'Page clipped at ' + width + 'x' + height);
            assert.equal(await page.locator('body').innerHTML(), before, 'The form and popup should not be restyled');
            assert.equal(await page.locator('meta[name="viewport"]').count(), 1);
            assert.equal(await page.locator('#code').evaluate(input => getComputedStyle(input).webkitTextSecurity), 'disc');
            assert.equal(await page.locator('input').first().evaluate(input => getComputedStyle(input).webkitTextSecurity), 'none');
        }
        assert.deepEqual(errors, []);
        console.log('Full page, keyboard focus, popup fit and pinch zoom settings passed at', sizes.length, 'sizes');
    } finally {
        await browser.close();
    }
}

run().catch(error => {
    console.error(error);
    process.exitCode = 1;
});
