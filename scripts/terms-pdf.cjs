// node scripts/terms-pdf.cjs [version] [HTML file] (requires Playwright with Chromium)
const { chromium } = require('playwright');
const fs = require('node:fs');
const [version = '2027-01', source = 'obchodni-podminky-vouchery.html'] = process.argv.slice(2);
(async () => {
    const browser = await chromium.launch();
    try {
        const page = await browser.newPage();
        const html = fs.readFileSync(source, 'utf8');
        if (!html.includes('Verze ' + version + '. ') && !html.includes('Verze ' + version + ' ')) throw Error('Nesouhlasí verze');
        await page.setContent('<html lang="cs"><meta charset="utf-8"><style>' + `
            body{font:10pt/1.29 Arial;color:#382922;margin:0}
            h1,h2,h3,a{color:#8e3724} h1{font: bold 22pt Georgia;margin:0}
            h2,h3{break-after:avoid;margin:11pt 0 3pt;font-size:12pt} h3{font-size:10.5pt}
            p{margin:4pt 0;orphans:3;widows:3} .eyebrow,.download{display:none}
            #formular{break-before:page} #formular p{margin:18pt 0} #formular h2{font: bold 19pt Georgia}
            ` + '</style>' + html.match(/<main[^>]*>([\s\S]*?)<\/main>/)[1] + '</html>');
        await page.pdf({ path: 'backend/src/main/resources/legal/podminky-' + version + '.pdf',
            format:'A4', margin:{top:'20mm',bottom:'20mm',left:'19mm',right:'19mm'},
            displayHeaderFooter:true, headerTemplate:'<span></span>',
            footerTemplate:'<div style="width:100%;margin:0 19mm;font:10px Arial;color:#785b4e;display:flex;justify-content:space-between"><span>S74 wine&amp;café · '+version+'</span><span><span class="pageNumber"></span> / <span class="totalPages"></span></span></div>' });
        if (source === 'obchodni-podminky-vouchery.html') {
            const file = 'podminky-' + version + '.pdf';
            fs.copyFileSync('backend/src/main/resources/legal/' + file, 'data/' + file);
        }
    } finally { await browser.close(); }
})();
