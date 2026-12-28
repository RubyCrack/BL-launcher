// Run with Node, Playwright and local Chrome. No server or network required.
const assert = require('node:assert/strict');
const path = require('node:path');
const { pathToFileURL } = require('node:url');
const { chromium } = require('playwright');

(async () => {
  const browser = await chromium.launch({ channel: 'chrome' });
  try {
    const page = await browser.newPage({ reducedMotion: 'reduce' });
    const errors = [];
    page.on('pageerror', error => errors.push(error.message));
    await page.route(/^https?:/, route => route.abort());
    await page.goto(pathToFileURL(path.resolve(__dirname, '../docs/index.html')).href);
    for (const width of [320, 390, 768, 900, 1024, 1440]) {
      await page.setViewportSize({ width, height: 800 });
      assert.equal(await page.evaluate(() => document.documentElement.scrollWidth), width);
      assert.ok(await page.locator('nav').isVisible());
      assert.ok((await page.locator('#demo-volume').boundingBox()).width >= 100);
      assert.ok(await page.locator('.classic-surface').evaluate(el => el.scrollWidth <= el.clientWidth + 1));
    }

    for (const [group, key, value] of [
      ['mode-tab', 'ArrowLeft', 'freeform'], ['theme', 'End', 'Light'],
      ['thermal', 'ArrowDown', 'warm'], ['style-tab', 'End', 'minimalista'],
      ['obd-mode', 'ArrowRight', 'on']
    ]) {
      await page.locator(`[data-${group}][aria-checked=true]`).press(key);
      assert.equal(await page.locator(`[data-${group}][aria-checked=true]`).getAttribute('data-' + group), value);
      assert.equal(await page.locator(`[data-${group}][tabindex="0"]`).count(), 1);
    }
    await page.locator('#sc-classic-btn').click();
    assert.match(await page.locator('#lightbox-img').getAttribute('src'), /obd_poster\.png$/);
    await page.emulateMedia({ reducedMotion: 'no-preference' });
    await page.waitForSelector('#lightbox-img[src$=".gif"]');
    await page.keyboard.press('Escape');
    await page.waitForSelector('#sc-classic-btn:focus');
    await page.locator('[data-style-tab=normal]').click();
    assert.ok(await page.locator('#classic-obd-toggle').isHidden());
    assert.match(await page.locator('#sc-classic-img').getAttribute('src'), /clasico_normal\.png$/);
    await page.evaluate(() => window.scrollTo({ top: 0, behavior: 'instant' }));
    await page.waitForSelector('#mini-launcher.offscreen');
    assert.equal(await page.locator('.vinyl-record').evaluate(el => getComputedStyle(el).animationPlayState), 'paused');
    await page.locator('.vinyl-record').scrollIntoViewIfNeeded();
    await page.waitForSelector('#mini-launcher:not(.offscreen)');
    assert.equal(await page.locator('.vinyl-record').evaluate(el => getComputedStyle(el).animationPlayState), 'running');
    assert.deepEqual(errors, []);
  } finally {
    await browser.close();
  }
})();
