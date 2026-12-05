// Opens each sample document in the viewer page inside headless Chrome, with a stand-in for the app's
// `Host` bridge, and checks what was drawn. Usage: node run.js <samples dir> [screenshots dir]
const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const www = path.resolve(__dirname, '../app/app/src/main/assets/www');
const samples = process.argv[2];
const shots = process.argv[3];

// name -> [expected type or 'fail', text that must be on the page, options]
const CASES = {
  'report.pdf': ['pdf', null, { pages: 12 }],
  'report.pdf#chunked': ['pdf', null, { pages: 12, chunked: true, find: ['pineapple', 7] }],
  'plan.docx#pages': ['docx', 'Project Plan', { reading: false, minPages: 1, fits: true }],
  'locked.pdf': ['pdf', null, { password: 'secret', pages: 2 }],
  'plan.docx': ['docx', 'Project Plan'],
  'noext': ['docx', 'Project Plan'],
  'sales.xlsx': ['sheet', 'Region 7'],
  'small.xls': ['sheet', 'Cake'],
  'data.csv': ['sheet', 'C, with comma'],
  'deck.pptx': ['pptx', 'Slide 2 title', { pages: 4 }],
  'deck.ppt': ['ppt', 'Slide 2 title'],
  'deck.odp': ['odp', 'Slide 2 title'],
  'plan.doc': ['doc', 'Paragraph 40'],
  'book.epub': ['epub', 'The morning came'],
  'memo.odt': ['odt', 'bold world'],
  'notes.txt': ['text', 'item number 199'],
  'data.json': ['text', '"d": "e"'],
  'readme.md': ['markdown', 'code block'],
  'letter.rtf': ['rtf', 'café'],
  'pic.png': ['image', null],
  'page.html': ['html', null],
  'mystery.bin': ['fail', null],
  'renamed.dat': ['fail', null],
};

(async () => {
  const browser = await chromium.launch({ executablePath: '/usr/bin/google-chrome', args: ['--allow-file-access-from-files=false'] });
  const worker = fs.readFileSync(path.join(www, 'lib/pdf.worker.min.js')).toString('base64');
  let bad = 0;
  for (const [name, [want, text, opt = {}]] of Object.entries(CASES)) {
    const file = path.join(samples, name.split('#')[0]);
    if (!fs.existsSync(file)) { console.log('SKIP ' + name); continue; }
    const ctx = await browser.newContext({ viewport: { width: 390, height: 780 }, deviceScaleFactor: 2, hasTouch: true, isMobile: true });
    const page = await ctx.newPage();
    const errors = [];
    page.on('pageerror', e => errors.push(String(e.message).slice(0, 200)));
    await page.exposeFunction('__asset', p => {
      const f = path.join(www, p);
      return fs.existsSync(f) ? fs.readFileSync(f).toString('base64') : null;
    });
    await page.addInitScript(({ name, data, worker, reading, chunked }) => {
      const bin = atob(data);
      window.__log = { events: [] };
      window.Host = {
        info: () => JSON.stringify({ name, size: bin.length, reading, dark: false, tv: false, chunked }),
        read: (off, len) => btoa(bin.substr(off, len)),
        asset: p => { if (p === 'lib/pdf.worker.min.js') return worker; throw new Error('no asset in test: ' + p); },
        ready: j => { window.__log.ready = JSON.parse(j); },
        failed: m => { window.__log.failed = m; },
        page: (c, t) => { window.__log.page = [c, t]; },
        needPassword: wrong => { window.__log.events.push('password' + (wrong ? '-wrong' : '')); window.__log.ask = true; },
        found: j => { window.__log.found = JSON.parse(j); },
        tap: () => { window.__log.events.push('tap'); },
      };
    }, { name: name.split('#')[0], data: fs.readFileSync(file).toString('base64'), worker, reading: opt.reading !== false, chunked: !!opt.chunked });
    await page.goto('file://' + www + '/viewer.html');
    if (opt.password) {
      await page.waitForFunction(() => window.__log.ask, null, { timeout: 20000 });
      await page.evaluate(() => { window.__log.ask = false; V.password('wrong'); });
      await page.waitForFunction(() => window.__log.ask, null, { timeout: 20000 });
      await page.evaluate(pw => V.password(pw), opt.password);
    }
    let res;
    try {
      await page.waitForFunction(() => window.__log.ready || window.__log.failed, null, { timeout: 40000 });
      await page.waitForTimeout(name.includes('.pdf') ? 1500 : 400);
      res = await page.evaluate(() => ({
        log: window.__log, text: document.getElementById('doc').innerText.slice(0, 200000),
        canvases: [...document.querySelectorAll('.page canvas')].filter(c => c.width > 0).length,
        wide: document.documentElement.scrollWidth, pwned: !!window.pwned,
      }));
    } catch (e) {
      res = { log: { failed: 'TIMEOUT ' + e.message.slice(0, 80) }, text: '', canvases: 0 };
    }
    const got = res.log.ready ? res.log.ready.type : 'fail';
    const problems = [];
    if (got !== want) problems.push(`type ${got} (${res.log.failed || ''}) != ${want}`);
    if (text && !res.text.includes(text)) problems.push(`text "${text}" not on page`);
    if (opt.pages && (!res.log.ready || res.log.ready.pages !== opt.pages)) problems.push(`pages ${res.log.ready && res.log.ready.pages} != ${opt.pages}`);
    if (want === 'pdf' && !res.canvases) problems.push('no page was drawn');
    if (res.pwned) problems.push('a script from the document ran');
    if (errors.length) problems.push('js errors: ' + errors.join(' | '));
    if (opt.password && res.log.events.join() !== 'password,password-wrong') problems.push('password flow: ' + res.log.events.join());
    if (opt.find && res.log.ready) {
      await page.evaluate(q => V.find(q), opt.find[0]);
      await page.waitForFunction(() => window.__log.found, null, { timeout: 20000 }).catch(() => {});
      await page.waitForTimeout(1200);
      const f = await page.evaluate(() => ({ found: window.__log.found, page: window.__log.page, hits: document.querySelectorAll('.textLayer span.hit').length }));
      if (!f.found || f.found.total !== 1 || f.found.page !== opt.find[1]) problems.push('find: ' + JSON.stringify(f.found));
      else if (!f.page || f.page[0] !== opt.find[1]) problems.push('find did not move to the page: ' + JSON.stringify(f.page));
      else if (!f.hits) problems.push('find did not highlight the words');
    }
    if (opt.minPages && (!res.log.ready || res.log.ready.pages < opt.minPages)) problems.push('pages ' + (res.log.ready && res.log.ready.pages));
    if (opt.fits && res.wide > 392) problems.push('page layout is wider than the screen: ' + res.wide);
    if (shots) await page.screenshot({ path: path.join(shots, name + '.png') });
    console.log((problems.length ? 'FAIL ' : 'ok   ') + name.padEnd(14) + ' ' + got.padEnd(9) + (res.log.ready ? ' pages=' + res.log.ready.pages : ' ' + (res.log.failed || '')) + ' width=' + res.wide + (problems.length ? '\n       ' + problems.join('\n       ') : ''));
    if (problems.length) bad++;
    await ctx.close();
  }
  await browser.close();
  process.exit(bad ? 1 : 0);
})();
