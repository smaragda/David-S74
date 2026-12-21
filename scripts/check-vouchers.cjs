// Spustit z kořene repozitáře. Prohlížeč používá jen soubory projektu a simulované odpovědi.
const { chromium } = require('playwright');
const assert = require('node:assert/strict');
const path = require('node:path');
const fs = require('node:fs');
const terms = 'podminky-2027-01.pdf';
assert.deepEqual(fs.readFileSync('data/' + terms), fs.readFileSync('backend/src/main/resources/legal/' + terms));
const origin = 'http://localhost:8000';
(async () => {
    const browser = await chromium.launch();
    try {
        const page = await browser.newPage({ viewport: { width: 360, height: 800 } });
        page.setDefaultTimeout(4000);
        const errors = [];
        const submissions = [];
        let maps = 0;
        let termsVersion = '2027-01';
        page.on('pageerror', e => errors.push(e.message));
        await page.route('**/*', route => {
            const req = route.request();
            const url = new URL(req.url());
            if (url.origin === origin) {
                const file = path.resolve('.' + url.pathname);
                if (file.startsWith(process.cwd() + path.sep) && fs.existsSync(file)) return route.fulfill({ path: file });
            }
            if (url.hostname === 'www.google.com') maps++;
            if (url.pathname === '/api/public/offers') return route.fulfill({ json: {
                validityMonths:12, termsVersion, testMode:false,
                offers:[{id:'CZK_500',amountCzk:500,label:'500 Kč'},
                    {id:'wine-gritsch-magnum',amountCzk:1199,label:'Magnum',productName:'Magnum'}]
            }});
            if (url.pathname === '/api/public/withdrawals') {
                submissions.push(req.postDataJSON());
                return route.fulfill({status:submissions.length === 1 ? 503 : 202,body:''});
            }
            return route.abort();
        });
        for (const file of ['index','vouchery','checkout?offer=CZK_500','checkout?offer=wine-gritsch-magnum',
            'order-success','soukromi','obchodni-podminky-vouchery','odstoupeni']) {
            const [name, search] = file.split('?');
            await page.goto(origin + '/' + name + '.html' + (search ? '?' + search : ''));
            await page.locator('.withdraw-link').waitFor();
            if (name === 'index') {
                await page.locator('#load-map').scrollIntoViewIfNeeded();
                assert.equal(maps, 0);
                await Promise.all([page.waitForRequest('https://www.google.com/maps/embed**'),page.click('#load-map')]);
            }
            if (name === 'checkout') {
                await page.locator('#terms').waitFor();
                assert.equal(await page.locator('#adult').isVisible(), search.includes('wine'));
            }
            assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true, file);
        }
        await page.fill('[name=name]', 'Jana Nová');
        await page.fill('[name=contract]', 'ABC12345');
        await page.fill('[name=email]', 'jana@example.com');
        await page.click('#withdrawal button');
        await page.getByText('Přijetí se nepodařilo', {exact:false}).waitFor();
        await page.click('#withdrawal button');
        await page.getByText('Odstoupení jsme přijali', {exact:false}).waitFor();
        assert.equal(submissions.length, 2);
        assert.deepEqual(submissions[0],submissions[1]);
        assert.equal(submissions[0].contract, 'ABC12345');
        termsVersion = '2026-12';
        await page.goto(origin + '/checkout.html?offer=CZK_500');
        await page.locator('#offer-error').waitFor();
        assert.equal(await page.locator('#terms').isVisible(), false);
        assert.deepEqual(errors, []);
        console.log('OK – web, mapa, nákup, odstoupení a opakování po výpadku');
    } finally { await browser.close(); }
})();
