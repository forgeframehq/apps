/*
 * Vanta Docs viewer. Runs inside the app's WebView with no network.
 *
 * The app exposes `Host`:
 *   Host.info()            -> JSON {name, size, reading, dark, tv}
 *   Host.read(offset, len) -> base64 of that part of the document
 *   Host.asset(path)       -> base64 of a bundled file under www/
 *   Host.ready(json), Host.page(current, total), Host.failed(message),
 *   Host.needPassword(wrong), Host.found(json), Host.tap()
 * The app calls `V.*` (bottom of this file).
 */
(function () {
  'use strict';

  var Host = window.Host;
  var doc = document.getElementById('doc');
  var statusBox = document.getElementById('status');
  var statusText = document.getElementById('statusText');
  var note = document.getElementById('note');
  var tabs = document.getElementById('tabs');

  var S = { name: '', size: 0, type: '', reading: true, dark: false, tv: false, bytes: null, pages: 0 };
  var loaded = {};

  // ------------------------------------------------------------------ helpers

  function b64(s) {
    var bin = atob(s), n = bin.length, u = new Uint8Array(n);
    for (var i = 0; i < n; i++) u[i] = bin.charCodeAt(i);
    return u;
  }

  function readRange(off, len) {
    return len <= 0 ? new Uint8Array(0) : b64(Host.read(off, len));
  }

  function readAll() {
    if (S.bytes) return S.bytes;
    var out = new Uint8Array(S.size), step = 1 << 20;
    for (var off = 0; off < S.size; off += step) out.set(readRange(off, Math.min(step, S.size - off)), off);
    S.bytes = out;
    return out;
  }

  function lib(file) {
    if (loaded[file]) return loaded[file];
    loaded[file] = new Promise(function (ok, bad) {
      var s = document.createElement('script');
      s.src = 'lib/' + file;
      s.onload = ok;
      s.onerror = function () { bad(new Error('A part of the app is missing (' + file + ')')); };
      document.head.appendChild(s);
    });
    return loaded[file];
  }

  function el(tag, cls, text) {
    var e = document.createElement(tag);
    if (cls) e.className = cls;
    if (text != null) e.textContent = text;
    return e;
  }

  function say(text) { statusText.textContent = text; }
  function tick() { return new Promise(function (r) { setTimeout(r, 0); }); }
  function ext(name) { var m = /\.([a-z0-9]+)$/i.exec(name); return m ? m[1].toLowerCase() : ''; }
  function showNote(text) { note.textContent = text; note.hidden = false; }

  function decodeText(u8) {
    if (u8.length >= 2 && u8[0] === 0xFF && u8[1] === 0xFE) return new TextDecoder('utf-16le').decode(u8.subarray(2));
    if (u8.length >= 2 && u8[0] === 0xFE && u8[1] === 0xFF) return new TextDecoder('utf-16be').decode(u8.subarray(2));
    try {
      return new TextDecoder('utf-8', { fatal: true }).decode(u8);
    } catch (e) {
      return new TextDecoder('windows-1252').decode(u8);
    }
  }

  /** Removes anything that could run code or call out from document-supplied HTML. */
  function clean(node) {
    var bad = node.querySelectorAll('script,iframe,object,embed,link,meta,base,form,style');
    for (var i = 0; i < bad.length; i++) bad[i].remove();
    var all = node.querySelectorAll('*');
    for (var j = 0; j < all.length; j++) {
      var a = all[j].attributes;
      for (var k = a.length - 1; k >= 0; k--) {
        var n = a[k].name.toLowerCase(), v = String(a[k].value).replace(/\s+/g, '').toLowerCase();
        if (n.indexOf('on') === 0 || v.indexOf('javascript:') === 0) all[j].removeAttribute(a[k].name);
      }
    }
    return node;
  }

  function mimeOf(name) {
    var m = { png: 'image/png', jpg: 'image/jpeg', jpeg: 'image/jpeg', gif: 'image/gif', webp: 'image/webp', svg: 'image/svg+xml', bmp: 'image/bmp' };
    return m[ext(name)] || 'application/octet-stream';
  }

  function resolve(base, rel) {
    rel = decodeURIComponent(rel.split('#')[0]);
    if (rel.charAt(0) === '/') return rel.slice(1);
    var parts = base.split('/');
    parts.pop();
    rel.split('/').forEach(function (p) {
      if (p === '..') parts.pop();
      else if (p && p !== '.') parts.push(p);
    });
    return parts.join('/');
  }

  // ------------------------------------------------------------------ working out what the file is

  var TEXT = 'txt log md markdown json xml yml yaml ini conf cfg properties csv tsv srt vtt sub nfo java kt js ts py c h cpp cs go rs rb php sh bat css sql gradle toml tex m3u m3u8 strm'.split(' ');
  var IMAGE = 'png jpg jpeg gif webp svg bmp'.split(' ');

  function sniff(name, head) {
    var e = ext(name);
    var isPdf = head[0] === 0x25 && head[1] === 0x50 && head[2] === 0x44 && head[3] === 0x46;
    var isZip = head[0] === 0x50 && head[1] === 0x4B;
    var isOle = head[0] === 0xD0 && head[1] === 0xCF && head[2] === 0x11 && head[3] === 0xE0;
    var isRtf = head[0] === 0x7B && head[1] === 0x5C && head[2] === 0x72 && head[3] === 0x74;
    if (isPdf || e === 'pdf') return 'pdf';
    if (isRtf) return 'rtf';
    if (isZip) {
      if ('docx docm dotx'.indexOf(e) >= 0 && e) return 'docx';
      if ('xlsx xlsm xlsb ods'.indexOf(e) >= 0 && e) return 'sheet';
      if ('pptx ppsx pptm'.indexOf(e) >= 0 && e) return 'pptx';
      if (e === 'epub') return 'epub';
      if (e === 'odt') return 'odt';
      if (e === 'odp') return 'odp';
      return 'zip';
    }
    if (isOle) {
      if (e === 'xls' || e === 'xlt') return 'sheet';
      if (e === 'ppt' || e === 'pps') return 'ppt';
      return 'doc';
    }
    if (e === 'csv' || e === 'tsv') return 'sheet';
    if (e === 'md' || e === 'markdown') return 'markdown';
    if (e === 'html' || e === 'htm' || e === 'xhtml') return 'html';
    if (IMAGE.indexOf(e) >= 0) return 'image';
    if (TEXT.indexOf(e) >= 0) return 'text';
    // Unknown ending: text if the start of the file reads as text.
    var odd = 0, n = Math.min(head.length, 2000);
    for (var i = 0; i < n; i++) if (head[i] === 0 || (head[i] < 9)) odd++;
    return n > 0 && odd === 0 ? 'text' : 'unknown';
  }

  /** A ZIP whose name didn't say what it is: look at what is inside. */
  function sniffZip(zip) {
    if (zip.file('word/document.xml')) return 'docx';
    if (zip.file('xl/workbook.xml') || zip.file('xl/workbook.bin')) return 'sheet';
    if (zip.file('ppt/presentation.xml')) return 'pptx';
    if (zip.file('META-INF/container.xml')) return 'epub';
    var mt = zip.file('mimetype');
    if (mt) {
      return mt.async('string').then(function (t) {
        if (t.indexOf('opendocument.text') >= 0) return 'odt';
        if (t.indexOf('opendocument.spreadsheet') >= 0) return 'sheet';
        if (t.indexOf('opendocument.presentation') >= 0) return 'odp';
        if (t.indexOf('epub') >= 0) return 'epub';
        return 'unknown';
      });
    }
    return 'unknown';
  }

  // ------------------------------------------------------------------ PDF

  var P = { pdf: null, pages: [], base: null, fit: 1, zoom: 1, queue: [], busy: false, current: 1, passwordCb: null, texts: {}, hits: [], hit: -1, query: '' };

  function HostCMaps() { }
  HostCMaps.prototype.fetch = function (o) {
    try {
      return Promise.resolve({ cMapData: b64(Host.asset('lib/cmaps/' + o.name + '.bcmap')), compressionType: 1 });
    } catch (e) {
      return Promise.reject(new Error('No character map ' + o.name));
    }
  };
  function HostFonts() { }
  HostFonts.prototype.fetch = function (o) {
    try {
      return Promise.resolve(b64(Host.asset('lib/fonts/' + o.filename)));
    } catch (e) {
      return Promise.reject(new Error('No font ' + o.filename));
    }
  };

  function renderPdf() {
    return lib('pdf.min.js').then(function () {
      var pdfjs = window.pdfjsLib;
      try {
        // A worker keeps scrolling smooth while pages draw. Built from the bundled file because the page has no server.
        var src = new TextDecoder().decode(b64(Host.asset('lib/pdf.worker.min.js')));
        pdfjs.GlobalWorkerOptions.workerSrc = URL.createObjectURL(new Blob([src], { type: 'text/javascript' }));
      } catch (e) {
        pdfjs.GlobalWorkerOptions.workerSrc = 'lib/pdf.worker.min.js';
      }
      var params = { CMapReaderFactory: HostCMaps, StandardFontDataFactory: HostFonts, useWorkerFetch: false, isEvalSupported: false, disableAutoFetch: true, disableStream: true };
      if (S.size > 12 * 1048576 || S.chunked) {
        // Big file: hand pdf.js pieces as it asks for them instead of loading it all into memory.
        var first = readRange(0, 65536);
        var transport = new pdfjs.PDFDataRangeTransport(S.size, first);
        transport.requestDataRange = function (begin, end) {
          setTimeout(function () { transport.onDataRange(begin, readRange(begin, end - begin)); }, 0);
        };
        params.range = transport;
        params.rangeChunkSize = 262144;
      } else {
        params.data = readAll();
        S.bytes = null; // pdf.js takes the buffer over
      }
      var task = pdfjs.getDocument(params);
      task.onPassword = function (update, reason) {
        P.passwordCb = update;
        statusBox.hidden = true;
        Host.needPassword(reason === 2);
      };
      return task.promise;
    }).then(function (pdf) {
      P.pdf = pdf;
      S.pages = pdf.numPages;
      return pdf.getPage(1);
    }).then(function (page) {
      P.base = page.getViewport({ scale: 1 });
      var box = el('div', 'pdf');
      doc.appendChild(box);
      for (var i = 1; i <= S.pages; i++) {
        var d = el('div', 'page');
        d.dataset.n = i;
        box.appendChild(d);
        P.pages.push({ n: i, div: d, state: 0, w: P.base.width, h: P.base.height, scale: 0 });
      }
      layoutPdf();
      watchPdf();
    });
  }

  function layoutPdf() {
    var width = document.documentElement.clientWidth;
    P.fit = Math.min(width / P.base.width, S.tv ? (window.innerHeight * 1.6) / P.base.height : 99);
    P.pages.forEach(function (p) {
      var k = P.fit * P.zoom;
      p.div.style.width = Math.floor(p.w * k) + 'px';
      p.div.style.height = Math.floor(p.h * k) + 'px';
    });
  }

  function watchPdf() {
    var seen = new IntersectionObserver(function (entries) {
      entries.forEach(function (en) {
        var p = P.pages[en.target.dataset.n - 1];
        p.near = en.isIntersecting;
        if (p.near) want(p);
        else if (p.state === 2) release(p);
      });
    }, { rootMargin: '900px 0px' });
    P.pages.forEach(function (p) { seen.observe(p.div); });
    var timer = 0;
    window.addEventListener('scroll', function () {
      if (timer) return;
      timer = setTimeout(function () { timer = 0; trackPage(); }, 120);
    }, { passive: true });
    if (window.visualViewport) {
      var zt = 0;
      window.visualViewport.addEventListener('resize', function () {
        clearTimeout(zt);
        zt = setTimeout(sharpen, 350); // redraw crisply once a pinch has settled
      });
    }
    var lastWidth = document.documentElement.clientWidth;
    window.addEventListener('resize', function () {
      // The app's bar showing or hiding changes only the height: nothing to lay out again.
      if (document.documentElement.clientWidth === lastWidth) return;
      lastWidth = document.documentElement.clientWidth;
      var top = P.current;
      layoutPdf();
      go(top);
      sharpen();
    });
  }

  function trackPage() {
    var mark = window.scrollY + window.innerHeight / 3, cur = 1;
    for (var i = 0; i < P.pages.length; i++) {
      if (P.pages[i].div.offsetTop <= mark) cur = i + 1; else break;
    }
    if (cur !== P.current) {
      P.current = cur;
      Host.page(cur, S.pages);
    }
  }

  function wantedScale(p) {
    var vs = window.visualViewport ? window.visualViewport.scale : 1;
    var k = P.fit * P.zoom * (window.devicePixelRatio || 1) * Math.max(1, vs);
    var cap = Math.sqrt((S.tv ? 4.5e6 : 9e6) / (p.w * p.h)); // keeps one page's bitmap within memory
    return Math.min(k, cap);
  }

  function want(p) {
    if (p.state === 1 || P.queue.indexOf(p) >= 0) return;
    if (p.state === 2 && Math.abs(p.scale - wantedScale(p)) / p.scale < 0.15) return;
    P.queue.push(p);
    pump();
  }

  function sharpen() {
    P.pages.forEach(function (p) { if (p.near) want(p); });
  }

  function release(p) {
    var c = p.div.querySelector('canvas');
    if (c) { c.width = 0; c.height = 0; }
    p.div.textContent = '';
    p.state = 0;
    p.scale = 0;
  }

  function pump() {
    if (P.busy) return;
    // Draw what is on screen first.
    P.queue.sort(function (a, b) { return Math.abs(a.n - P.current) - Math.abs(b.n - P.current); });
    var p = P.queue.shift();
    if (!p) return;
    if (!p.near) { pump(); return; }
    P.busy = true;
    var was = p.state;
    p.state = 1;
    drawPage(p).then(function () {
      p.state = 2;
    }, function () {
      p.state = was === 2 ? 2 : 0;
    }).then(function () {
      P.busy = false;
      pump();
    });
  }

  function drawPage(p) {
    return P.pdf.getPage(p.n).then(function (page) {
      var one = page.getViewport({ scale: 1 });
      if (Math.abs(one.width - p.w) > 1 || Math.abs(one.height - p.h) > 1) {
        p.w = one.width;
        p.h = one.height;
        var k = P.fit * P.zoom;
        p.div.style.width = Math.floor(p.w * k) + 'px';
        p.div.style.height = Math.floor(p.h * k) + 'px';
      }
      var scale = wantedScale(p);
      var vp = page.getViewport({ scale: scale });
      var canvas = document.createElement('canvas');
      canvas.width = Math.floor(vp.width);
      canvas.height = Math.floor(vp.height);
      var ctx = canvas.getContext('2d', { alpha: false });
      return page.render({ canvasContext: ctx, viewport: vp }).promise.then(function () {
        var old = p.div.querySelector('canvas');
        if (old) { old.width = 0; old.remove(); }
        p.div.insertBefore(canvas, p.div.firstChild);
        p.scale = scale;
        if (p.div.querySelector('.textLayer')) return null;
        return textOf(p.n, page).then(function (tc) {
          var css = P.fit * P.zoom;
          var layer = el('div', 'textLayer');
          layer.style.setProperty('--scale-factor', css);
          p.div.appendChild(layer);
          var done = window.pdfjsLib.renderTextLayer({ textContentSource: tc, container: layer, viewport: page.getViewport({ scale: css }), textDivs: [] });
          return done.promise.then(function () { markHits(p); });
        }).catch(function () { });
      });
    });
  }

  function textOf(n, page) {
    if (P.texts[n]) return Promise.resolve(P.texts[n]);
    var get = page ? Promise.resolve(page) : P.pdf.getPage(n);
    return get.then(function (pg) { return pg.getTextContent(); }).then(function (tc) {
      P.texts[n] = tc;
      return tc;
    });
  }

  function go(n) {
    n = Math.max(1, Math.min(S.pages, n));
    var p = P.pages[n - 1];
    if (p) window.scrollTo(0, p.div.offsetTop - 4);
    trackPage();
  }

  function markHits(p) {
    var spans = p.div.querySelectorAll('.textLayer span');
    var q = P.query.toLowerCase();
    for (var i = 0; i < spans.length; i++) {
      var on = q && spans[i].textContent.toLowerCase().indexOf(q) >= 0;
      spans[i].classList.toggle('hit', !!on);
    }
  }

  /** Looks through every page's text; reports the pages that contain the words. */
  function findPdf(q) {
    P.query = q;
    P.hits = [];
    P.hit = -1;
    var mine = q;
    var low = q.toLowerCase();
    var n = 1;
    function step() {
      if (P.query !== mine) return null;
      if (n > S.pages) return null;
      var at = n++;
      return textOf(at).then(function (tc) {
        var s = tc.items.map(function (i) { return i.str; }).join(' ').toLowerCase();
        if (s.indexOf(low) >= 0 || s.replace(/\s+/g, '').indexOf(low.replace(/\s+/g, '')) >= 0) P.hits.push(at);
        return at % 20 === 0 ? tick() : null;
      }).then(step);
    }
    return step().then(function () {
      if (P.query !== mine) return;
      P.pages.forEach(function (p) { if (p.state === 2) markHits(p); });
      if (P.hits.length) {
        // Start from the first hit at or after the page being read.
        P.hit = 0;
        for (var i = 0; i < P.hits.length; i++) if (P.hits[i] >= P.current) { P.hit = i; break; }
        go(P.hits[P.hit]);
      }
      Host.found(JSON.stringify({ query: q, total: P.hits.length, index: P.hit, page: P.hits[P.hit] || 0 }));
    });
  }

  // ------------------------------------------------------------------ Word

  var docxScale = 0;

  function renderDocx() {
    // One after the other: the Word library looks for JSZip at the moment it loads.
    return lib('jszip.min.js').then(function () { return lib('docx-preview.min.js'); }).then(function () {
      doc.textContent = '';
      doc.classList.toggle('reading', S.reading);
      var holder = el('div');
      doc.appendChild(holder);
      return window.docx.renderAsync(readAll(), holder, null, {
        className: 'docx', inWrapper: true, ignoreWidth: S.reading, ignoreHeight: S.reading, breakPages: !S.reading,
        ignoreLastRenderedPageBreak: false, renderHeaders: !S.reading, renderFooters: !S.reading, useBase64URL: true, experimental: true
      });
    }).then(function () {
      var tables = doc.querySelectorAll('section.docx table');
      if (S.reading) {
        for (var i = 0; i < tables.length; i++) {
          if (tables[i].parentNode.closest('table')) continue;
          var box = el('div', 'tablebox');
          tables[i].parentNode.insertBefore(box, tables[i]);
          box.appendChild(tables[i]);
        }
        S.pages = 0;
      } else {
        S.pages = doc.querySelectorAll('section.docx').length;
        fitDocx();
        window.addEventListener('resize', fitDocx);
        trackSections('section.docx');
      }
    });
  }

  /** Page layout: shrink whole pages so one page is exactly as wide as the screen. */
  function fitDocx() {
    var wrap = doc.querySelector('.docx-wrapper');
    if (!wrap || S.reading) return;
    wrap.style.zoom = 1;
    var widest = 0;
    var secs = wrap.querySelectorAll('section.docx');
    for (var i = 0; i < secs.length; i++) widest = Math.max(widest, secs[i].offsetWidth);
    if (!widest) return;
    docxScale = Math.min(1.6, document.documentElement.clientWidth / widest);
    wrap.style.zoom = docxScale;
  }

  function trackSections(selector) {
    var timer = 0;
    var cur = 0;
    function check() {
      timer = 0;
      var list = doc.querySelectorAll(selector), mark = window.innerHeight / 3, at = 1;
      for (var i = 0; i < list.length; i++) {
        if (list[i].getBoundingClientRect().top <= mark) at = i + 1; else break;
      }
      if (at !== cur) { cur = at; S.current = at; Host.page(at, list.length); }
    }
    window.addEventListener('scroll', function () { if (!timer) timer = setTimeout(check, 120); }, { passive: true });
    check();
  }

  function goSection(selector, n) {
    var list = doc.querySelectorAll(selector);
    if (!list.length) return;
    var t = list[Math.max(0, Math.min(list.length - 1, n - 1))];
    window.scrollTo(0, t.getBoundingClientRect().top + window.scrollY - 4);
  }

  // ------------------------------------------------------------------ spreadsheets

  var ROWS = 1500;

  function renderSheet() {
    return lib('xlsx.full.min.js').then(function () {
      var X = window.XLSX;
      var e = ext(S.name);
      var wb = (e === 'csv' || e === 'tsv')
        ? X.read(decodeText(readAll()), { type: 'string', raw: false, FS: e === 'tsv' ? '\t' : undefined })
        : X.read(readAll(), { type: 'array', cellDates: true });
      var names = wb.SheetNames.filter(function (n, i) {
        var meta = wb.Workbook && wb.Workbook.Sheets && wb.Workbook.Sheets[i];
        return !(meta && meta.Hidden);
      });
      if (!names.length) names = wb.SheetNames;
      var box = el('div', 'grid');
      doc.appendChild(box);
      function show(name, limit) {
        box.textContent = '';
        box.scrollTop = 0;
        window.scrollTo(0, 0);
        var ws = wb.Sheets[name];
        if (!ws || !ws['!ref']) { box.appendChild(el('div', 'fail', 'This sheet is empty.')); return; }
        var range = X.utils.decode_range(ws['!ref']);
        var lastRow = Math.min(range.e.r, range.s.r + limit - 1);
        var lastCol = Math.min(range.e.c, range.s.c + 199);
        var merged = {}, skip = {};
        (ws['!merges'] || []).forEach(function (m) {
          merged[m.s.r + ':' + m.s.c] = m;
          for (var r = m.s.r; r <= m.e.r; r++) for (var c = m.s.c; c <= m.e.c; c++) if (r !== m.s.r || c !== m.s.c) skip[r + ':' + c] = 1;
        });
        var table = el('table'), thead = el('thead'), tbody = el('tbody'), hr = el('tr');
        hr.appendChild(el('th', 'rc', ''));
        for (var c = range.s.c; c <= lastCol; c++) hr.appendChild(el('th', 'rc', X.utils.encode_col(c)));
        thead.appendChild(hr);
        for (var r = range.s.r; r <= lastRow; r++) {
          var tr = el('tr');
          tr.appendChild(el('th', 'rc', String(r + 1)));
          for (var cc = range.s.c; cc <= lastCol; cc++) {
            if (skip[r + ':' + cc]) continue;
            var cell = ws[X.utils.encode_cell({ r: r, c: cc })];
            var td = el('td', cell && cell.t === 'n' ? 'num' : '', cell ? (cell.w != null ? cell.w : (cell.v instanceof Date ? cell.v.toLocaleDateString() : String(cell.v == null ? '' : cell.v))) : '');
            var m = merged[r + ':' + cc];
            if (m) { td.rowSpan = m.e.r - m.s.r + 1; td.colSpan = m.e.c - m.s.c + 1; }
            tr.appendChild(td);
          }
          tbody.appendChild(tr);
        }
        table.appendChild(thead);
        table.appendChild(tbody);
        box.appendChild(table);
        if (range.e.r > lastRow) {
          var more = el('button', 'more', 'Show more rows (' + (range.e.r - lastRow) + ' left)');
          more.onclick = function () { var y = window.scrollY; show(name, limit + ROWS * 2); window.scrollTo(0, y); };
          box.appendChild(more);
        }
      }
      if (names.length > 1) {
        tabs.hidden = false;
        names.forEach(function (n, i) {
          var b = el('button', i === 0 ? 'on' : '', n);
          b.onclick = function () {
            var on = tabs.querySelector('.on');
            if (on) on.className = '';
            b.className = 'on';
            show(n, ROWS);
          };
          tabs.appendChild(b);
        });
      }
      show(names[0], ROWS);
    });
  }

  // ------------------------------------------------------------------ PowerPoint

  function renderPptx() {
    return lib('jszip.min.js').then(function () { return lib('pptx-preview.umd.js'); }).then(function () {
      var w = Math.min(document.documentElement.clientWidth, S.tv ? 1100 : 1400);
      var holder = el('div', 'slides');
      doc.appendChild(holder);
      var viewer = window.pptxPreview.init(holder, { width: w, height: Math.round(w * 9 / 16), mode: 'scroll' });
      return viewer.preview(readAll().buffer).then(function () {
        var slides = holder.querySelectorAll('.pptx-preview-slide-wrapper');
        if (!slides.length) throw new Error('no slides');
        S.pages = slides.length;
        trackSections('.pptx-preview-slide-wrapper');
      });
    }).catch(function () {
      // The full renderer could not handle this file: show each slide's words and pictures instead.
      doc.textContent = '';
      return slideText();
    });
  }

  function slideText() {
    return lib('jszip.min.js').then(function () { return window.JSZip.loadAsync(readAll()); }).then(function (zip) {
      var names = Object.keys(zip.files).filter(function (n) { return /^ppt\/slides\/slide\d+\.xml$/.test(n); });
      names.sort(function (a, b) { return parseInt(a.replace(/\D+/g, ''), 10) - parseInt(b.replace(/\D+/g, ''), 10); });
      var box = el('div', 'slides');
      doc.appendChild(box);
      showNote('Showing the words on each slide. The slide design could not be drawn.');
      S.pages = names.length;
      var chain = Promise.resolve();
      names.forEach(function (name, i) {
        chain = chain.then(function () { return zip.file(name).async('string'); }).then(function (xml) {
          var x = new DOMParser().parseFromString(xml, 'application/xml');
          var card = el('div', 'slide');
          card.appendChild(el('div', 'n', 'Slide ' + (i + 1)));
          var paras = x.getElementsByTagName('a:p');
          for (var p = 0; p < paras.length; p++) {
            var runs = paras[p].getElementsByTagName('a:t'), t = '';
            for (var r = 0; r < runs.length; r++) t += runs[r].textContent;
            if (t.trim()) card.appendChild(el('p', '', t));
          }
          box.appendChild(card);
        });
      });
      return chain.then(function () { trackSections('.slide'); });
    });
  }

  // ------------------------------------------------------------------ old Word and PowerPoint (binary)

  function renderDoc() {
    return lib('xlsx.full.min.js').then(function () {
      var cfb = window.XLSX.CFB.read(readAll(), { type: 'array' });
      function stream(name) {
        var f = window.XLSX.CFB.find(cfb, name);
        return f && f.content ? (f.content instanceof Uint8Array ? f.content : new Uint8Array(f.content)) : null;
      }
      var wd = stream('WordDocument');
      if (!wd) {
        if (stream('PowerPoint Document')) return renderPpt(stream('PowerPoint Document'));
        if (stream('Workbook') || stream('Book')) { doc.textContent = ''; return renderSheet(); }
        throw new Error('This file is in an old format the app cannot read.');
      }
      var v = new DataView(wd.buffer, wd.byteOffset, wd.byteLength);
      var flags = v.getUint16(0x0A, true);
      var table = stream((flags & 0x0200) ? '1Table' : '0Table');
      if (!table) throw new Error('This Word file is damaged or locked with a password.');
      if (flags & 0x0100) throw new Error('This Word file is locked with a password.');
      var ccpText = v.getInt32(0x4C, true);
      var fcClx = v.getUint32(0x01A2, true), lcbClx = v.getUint32(0x01A6, true);
      var t = new DataView(table.buffer, table.byteOffset, table.byteLength);
      var pos = fcClx, end = fcClx + lcbClx, text = '';
      while (pos < end && t.getUint8(pos) === 1) pos += 3 + t.getUint16(pos + 1, true);
      if (pos >= end || t.getUint8(pos) !== 2) throw new Error('This Word file could not be read.');
      var lcb = t.getUint32(pos + 1, true);
      pos += 5;
      var n = (lcb - 4) / 12;
      var cp1252 = new TextDecoder('windows-1252'), u16 = new TextDecoder('utf-16le');
      for (var i = 0; i < n && text.length < ccpText; i++) {
        var a = t.getUint32(pos + i * 4, true), b = t.getUint32(pos + (i + 1) * 4, true);
        var fc = t.getUint32(pos + (n + 1) * 4 + i * 8 + 2, true);
        var count = b - a;
        if (fc & 0x40000000) {
          var off = (fc & 0x3FFFFFFF) / 2;
          text += cp1252.decode(wd.subarray(off, off + count));
        } else {
          text += u16.decode(wd.subarray(fc, fc + count * 2));
        }
      }
      text = text.slice(0, ccpText);
      // Drop field instructions (between 0x13 and 0x14), keep what they display.
      text = text.replace(/\x13[^\x14\x15]*\x14/g, '').replace(/[\x13\x15\x01\x08]/g, '');
      var paper = el('div', 'sheet-paper');
      text.split(/[\r\x0c]/).forEach(function (line) {
        var s = line.replace(/\x07/g, '\t').replace(/\x0b/g, '\n').replace(/[\x00-\x08\x0e-\x1f]/g, '');
        var p = el('p', '', s);
        p.style.whiteSpace = 'pre-wrap';
        if (s.trim()) paper.appendChild(p);
      });
      doc.appendChild(paper);
      showNote('Old Word format (.doc): showing the text. Pictures and layout are not drawn.');
    });
  }

  function renderPpt(data) {
    var v = new DataView(data.buffer, data.byteOffset, data.byteLength);
    var u16 = new TextDecoder('utf-16le'), latin = new TextDecoder('windows-1252');
    var out = [];
    function walk(pos, end) {
      while (pos + 8 <= end) {
        var ver = v.getUint16(pos, true) & 0xF, type = v.getUint16(pos + 2, true), len = v.getUint32(pos + 4, true);
        var body = pos + 8;
        if (body + len > end) break;
        if (type === 0x0FA0) out.push(u16.decode(data.subarray(body, body + len)));
        else if (type === 0x0FA8) out.push(latin.decode(data.subarray(body, body + len)));
        else if (ver === 0xF) walk(body, body + len);
        pos = body + len;
      }
    }
    walk(0, data.length);
    var paper = el('div', 'sheet-paper');
    var seen = {};
    out.forEach(function (s) {
      s = s.replace(/[\r\x0b]/g, '\n').trim();
      if (!s || seen[s] || /^(Click to edit|\*)$/i.test(s)) return;
      seen[s] = 1;
      var p = el('p', '', s);
      p.style.whiteSpace = 'pre-wrap';
      paper.appendChild(p);
    });
    if (!paper.childNodes.length) throw new Error('No text was found in this presentation.');
    doc.appendChild(paper);
    showNote('Old PowerPoint format (.ppt): showing the text only.');
    return null;
  }

  // ------------------------------------------------------------------ ebooks and OpenDocument

  function zipOpen() {
    return lib('jszip.min.js').then(function () { return window.JSZip.loadAsync(readAll()); });
  }

  function blobUrl(zip, path, cache) {
    if (cache[path]) return cache[path];
    var f = zip.file(path);
    if (!f) return Promise.resolve('');
    cache[path] = f.async('uint8array').then(function (u) {
      return URL.createObjectURL(new Blob([u], { type: mimeOf(path) }));
    });
    return cache[path];
  }

  function renderEpub() {
    var zip, cache = {};
    return zipOpen().then(function (z) {
      zip = z;
      var c = zip.file('META-INF/container.xml');
      if (!c) throw new Error('This ebook is missing its contents list.');
      return c.async('string');
    }).then(function (xml) {
      var m = /full-path\s*=\s*["']([^"']+)["']/.exec(xml);
      if (!m) throw new Error('This ebook is missing its contents list.');
      var opfPath = m[1];
      return zip.file(opfPath).async('string').then(function (opf) {
        if (zip.file('META-INF/encryption.xml') && /EncryptedData/.test(opf + '')) { /* fonts are often obfuscated; carry on */ }
        var x = new DOMParser().parseFromString(opf, 'application/xml');
        var items = {};
        var man = x.getElementsByTagName('item');
        for (var i = 0; i < man.length; i++) items[man[i].getAttribute('id')] = resolve(opfPath, man[i].getAttribute('href'));
        var spine = [], refs = x.getElementsByTagName('itemref');
        for (var j = 0; j < refs.length; j++) {
          var p = items[refs[j].getAttribute('idref')];
          if (p && zip.file(p)) spine.push(p);
        }
        if (!spine.length) throw new Error('This ebook has no chapters the app can read (it may be copy-protected).');
        var paper = el('div', 'sheet-paper');
        doc.appendChild(paper);
        var index = {};
        spine.forEach(function (p, k) { index[p] = 'ch-' + k; });
        var chain = Promise.resolve();
        spine.forEach(function (path, k) {
          chain = chain.then(function () { return zip.file(path).async('string'); }).then(function (html) {
            var d = new DOMParser().parseFromString(html, 'text/html');
            var ch = el('div', 'chapter');
            ch.id = 'ch-' + k;
            var body = clean(d.body);
            var jobs = [];
            var imgs = body.querySelectorAll('img,image');
            for (var a = 0; a < imgs.length; a++) {
              (function (im) {
                var attr = im.hasAttribute('src') ? 'src' : (im.hasAttribute('xlink:href') ? 'xlink:href' : 'href');
                var src = im.getAttribute(attr);
                if (!src || /^data:/.test(src)) return;
                im.removeAttribute(attr);
                jobs.push(blobUrl(zip, resolve(path, src), cache).then(function (u) { if (u) im.setAttribute(attr, u); }));
              })(imgs[a]);
            }
            var links = body.querySelectorAll('a[href]');
            for (var b = 0; b < links.length; b++) {
              var href = links[b].getAttribute('href');
              if (/^[a-z]+:/i.test(href)) { links[b].removeAttribute('href'); continue; }
              var target = index[resolve(path, href)];
              var frag = href.indexOf('#') >= 0 ? href.slice(href.indexOf('#') + 1) : '';
              links[b].setAttribute('href', '#' + (frag && href.charAt(0) === '#' ? frag : (target || frag)));
            }
            while (body.firstChild) ch.appendChild(body.firstChild);
            paper.appendChild(ch);
            return Promise.all(jobs).then(function () { return k % 5 === 4 ? tick() : null; });
          }).catch(function () { });
        });
        return chain;
      });
    });
  }

  function renderOdf(slides) {
    var zip, cache = {};
    return zipOpen().then(function (z) {
      zip = z;
      var c = zip.file('content.xml');
      if (!c) throw new Error('This file could not be read.');
      return c.async('string');
    }).then(function (xml) {
      var x = new DOMParser().parseFromString(xml, 'application/xml');
      var styles = {};
      var st = x.getElementsByTagName('style:style');
      for (var i = 0; i < st.length; i++) {
        var tp = st[i].getElementsByTagName('style:text-properties')[0];
        if (!tp) continue;
        styles[st[i].getAttribute('style:name')] = {
          b: tp.getAttribute('fo:font-weight') === 'bold',
          i: tp.getAttribute('fo:font-style') === 'italic',
          u: !!tp.getAttribute('style:text-underline-style') && tp.getAttribute('style:text-underline-style') !== 'none'
        };
      }
      var jobs = [];
      function inline(src, dst) {
        for (var n = src.firstChild; n; n = n.nextSibling) {
          if (n.nodeType === 3) { dst.appendChild(document.createTextNode(n.nodeValue)); continue; }
          if (n.nodeType !== 1) continue;
          var name = n.nodeName;
          if (name === 'text:span') {
            var s = styles[n.getAttribute('text:style-name')] || {};
            var e = el('span');
            if (s.b) e.style.fontWeight = '700';
            if (s.i) e.style.fontStyle = 'italic';
            if (s.u) e.style.textDecoration = 'underline';
            inline(n, e);
            dst.appendChild(e);
          } else if (name === 'text:s') {
            dst.appendChild(document.createTextNode(new Array((parseInt(n.getAttribute('text:c'), 10) || 1) + 1).join(' ')));
          } else if (name === 'text:tab') {
            dst.appendChild(document.createTextNode('\t'));
          } else if (name === 'text:line-break') {
            dst.appendChild(el('br'));
          } else if (name === 'draw:image') {
            (function (href) {
              if (!href) return;
              var im = el('img');
              dst.appendChild(im);
              jobs.push(blobUrl(zip, href, cache).then(function (u) { if (u) im.src = u; }));
            })(n.getAttribute('xlink:href'));
          } else if (name === 'text:note') {
            /* footnotes are left out of the running text */
          } else {
            inline(n, dst);
          }
        }
      }
      function block(src, dst) {
        for (var n = src.firstChild; n; n = n.nextSibling) {
          if (n.nodeType !== 1) continue;
          var name = n.nodeName, e;
          if (name === 'text:h') {
            e = el('h' + Math.max(1, Math.min(6, parseInt(n.getAttribute('text:outline-level'), 10) || 2)));
            inline(n, e);
            dst.appendChild(e);
          } else if (name === 'text:p') {
            e = el('p');
            e.style.whiteSpace = 'pre-wrap';
            var ps = styles[n.getAttribute('text:style-name')] || {};
            if (ps.b) e.style.fontWeight = '700';
            if (ps.i) e.style.fontStyle = 'italic';
            inline(n, e);
            dst.appendChild(e);
          } else if (name === 'text:list') {
            e = el('ul');
            for (var li = n.firstChild; li; li = li.nextSibling) {
              if (li.nodeType !== 1) continue;
              var item = el('li');
              block(li, item);
              e.appendChild(item);
            }
            dst.appendChild(e);
          } else if (name === 'table:table') {
            var box = el('div', 'tablebox');
            e = el('table');
            var rows = n.getElementsByTagName('table:table-row');
            for (var r = 0; r < rows.length; r++) {
              if (rows[r].parentNode !== n && rows[r].parentNode.parentNode !== n) continue;
              var tr = el('tr');
              for (var c = rows[r].firstChild; c; c = c.nextSibling) {
                if (c.nodeType !== 1 || c.nodeName !== 'table:table-cell') continue;
                var td = el('td');
                block(c, td);
                tr.appendChild(td);
              }
              e.appendChild(tr);
            }
            box.appendChild(e);
            dst.appendChild(box);
          } else {
            block(n, dst);
          }
        }
      }
      if (slides) {
        var box = el('div', 'slides');
        doc.appendChild(box);
        var pages = x.getElementsByTagName('draw:page');
        for (var p = 0; p < pages.length; p++) {
          var card = el('div', 'slide');
          card.appendChild(el('div', 'n', 'Slide ' + (p + 1)));
          block(pages[p], card);
          box.appendChild(card);
        }
        S.pages = pages.length;
        showNote('Showing the words and pictures on each slide. The slide design is not drawn.');
        trackSections('.slide');
      } else {
        var paper = el('div', 'sheet-paper');
        var body = x.getElementsByTagName('office:text')[0] || x.documentElement;
        block(body, paper);
        doc.appendChild(paper);
      }
      return Promise.all(jobs);
    });
  }

  // ------------------------------------------------------------------ text, RTF, markdown, pictures, web pages

  var TEXT_STEP = 400000;

  function paperText(text) {
    var paper = el('div', 'sheet-paper');
    var shown = 0;
    var more = el('button', 'more', '');
    function add() {
      var part = text.slice(shown, shown + TEXT_STEP);
      shown += part.length;
      paper.insertBefore(el('pre', 'plain', part), more);
      more.hidden = shown >= text.length;
      more.textContent = 'Show more (' + Math.round((text.length - shown) / 1000) + ' K characters left)';
    }
    more.onclick = add;
    paper.appendChild(more);
    add();
    doc.appendChild(paper);
  }

  function renderText() {
    var text = decodeText(readAll());
    if (ext(S.name) === 'json' && text.length < 3000000) {
      try { text = JSON.stringify(JSON.parse(text), null, 2); } catch (e) { /* show as written */ }
    }
    paperText(text);
    return Promise.resolve();
  }

  function renderMarkdown() {
    return lib('marked.umd.js').then(function () {
      var paper = el('div', 'sheet-paper');
      var d = new DOMParser().parseFromString(window.marked.parse(decodeText(readAll())), 'text/html');
      var body = clean(d.body);
      var imgs = body.querySelectorAll('img');
      for (var i = 0; i < imgs.length; i++) if (!/^data:/.test(imgs[i].getAttribute('src') || '')) imgs[i].remove();
      while (body.firstChild) paper.appendChild(body.firstChild);
      doc.appendChild(paper);
    });
  }

  function renderRtf() {
    var src = new TextDecoder('windows-1252').decode(readAll());
    var out = '', depth = 0, skipAt = -1, i = 0, n = src.length, uc = 1, skipChars = 0;
    var SKIP = /^(fonttbl|colortbl|stylesheet|info|pict|object|header|footer|headerl|headerr|footerl|footerr|themedata|colorschememapping|latentstyles|datastore|generator|listtable|listoverridetable|rsidtbl|xmlnstbl|mmathPr|fldinst)$/;
    function emit(s) {
      if (skipAt >= 0) return;
      if (skipChars > 0) { skipChars--; return; }
      out += s;
    }
    while (i < n) {
      var ch = src.charAt(i);
      if (ch === '{') { depth++; i++; }
      else if (ch === '}') { if (skipAt === depth) skipAt = -1; depth--; i++; }
      else if (ch === '\\') {
        var nx = src.charAt(i + 1);
        if (nx === '\\' || nx === '{' || nx === '}') { emit(nx); i += 2; }
        else if (nx === "'") { var code = parseInt(src.substr(i + 2, 2), 16); if (skipAt < 0) { if (skipChars > 0) skipChars--; else out += new TextDecoder('windows-1252').decode(new Uint8Array([code])); } i += 4; }
        else if (nx === '*') { if (skipAt < 0) skipAt = depth; i += 2; }
        else if (nx === '~') { emit(' '); i += 2; }
        else if (nx === '\n' || nx === '\r') { emit('\n'); i += 2; }
        else {
          var m = /^\\([a-zA-Z]+)(-?\d+)? ?/.exec(src.substr(i, 40));
          if (!m) { i += 2; continue; }
          var w = m[1], arg = m[2] == null ? null : parseInt(m[2], 10);
          i += m[0].length;
          if (SKIP.test(w)) { if (skipAt < 0) skipAt = depth; }
          else if (w === 'par' || w === 'line' || w === 'row') emit('\n');
          else if (w === 'tab' || w === 'cell') emit('\t');
          else if (w === 'uc') uc = arg == null ? 1 : arg;
          else if (w === 'u' && arg != null) { if (skipAt < 0) { out += String.fromCharCode(arg < 0 ? arg + 65536 : arg); skipChars = uc; } }
          else if (w === 'emdash') emit('—');
          else if (w === 'endash') emit('–');
          else if (w === 'lquote') emit('‘');
          else if (w === 'rquote') emit('’');
          else if (w === 'ldblquote') emit('“');
          else if (w === 'rdblquote') emit('”');
          else if (w === 'bullet') emit('•');
        }
      }
      else if (ch === '\r' || ch === '\n') { i++; }
      else { emit(ch); i++; }
    }
    var paper = el('div', 'sheet-paper');
    out.split('\n').forEach(function (line) {
      var p = el('p', '', line);
      p.style.whiteSpace = 'pre-wrap';
      if (line.trim()) paper.appendChild(p);
    });
    doc.appendChild(paper);
    showNote('Rich Text file: showing the text. Fonts and layout are simplified.');
    return Promise.resolve();
  }

  function renderImage() {
    var box = el('div', 'picture');
    var im = el('img');
    im.alt = S.name;
    im.src = URL.createObjectURL(new Blob([readAll()], { type: mimeOf(S.name) }));
    box.appendChild(im);
    doc.appendChild(box);
    return new Promise(function (ok, bad) {
      im.onload = ok;
      im.onerror = function () { bad(new Error('This picture is damaged or in a format the app cannot show.')); };
    });
  }

  function renderHtml() {
    var f = el('iframe', 'web');
    f.setAttribute('sandbox', ''); // no scripts, no forms, no navigation
    f.src = URL.createObjectURL(new Blob([readAll()], { type: 'text/html' }));
    doc.appendChild(f);
    return Promise.resolve();
  }

  // ------------------------------------------------------------------ opening

  var RENDER = {
    pdf: renderPdf, docx: renderDocx, sheet: renderSheet, pptx: renderPptx, doc: renderDoc, ppt: renderDoc,
    epub: renderEpub, odt: function () { return renderOdf(false); }, odp: function () { return renderOdf(true); },
    text: renderText, markdown: renderMarkdown, rtf: renderRtf, image: renderImage, html: renderHtml
  };
  var LABEL = {
    pdf: 'PDF', docx: 'Word', sheet: 'Spreadsheet', pptx: 'PowerPoint', doc: 'Word (old format)', ppt: 'PowerPoint (old format)',
    epub: 'Ebook', odt: 'OpenDocument text', odp: 'OpenDocument slides', text: 'Text', markdown: 'Markdown', rtf: 'Rich Text',
    image: 'Picture', html: 'Web page'
  };

  function fail(message) {
    statusBox.hidden = true;
    doc.textContent = '';
    var box = el('div', 'fail');
    box.appendChild(el('b', '', "Can't show this file"));
    box.appendChild(document.createTextNode(message));
    doc.appendChild(box);
    Host.failed(message);
  }

  function open() {
    var info = JSON.parse(Host.info());
    S.name = info.name || 'file';
    S.size = info.size || 0;
    S.reading = info.reading !== false;
    S.dark = !!info.dark;
    S.tv = !!info.tv;
    S.chunked = !!info.chunked; // tests use this to exercise the big-file path with a small file
    document.documentElement.classList.toggle('dark', S.dark);
    if (S.size <= 0) { fail('The file is empty or could not be read.'); return; }
    var head = readRange(0, Math.min(S.size, 4096));
    var type = sniff(S.name, head);
    var limit = type === 'pdf' ? 2e9 : (S.tv ? 60e6 : 150e6);
    if (S.size > limit) { fail('This file is ' + Math.round(S.size / 1048576) + ' MB, which is too large to open on this device.'); return; }
    say('Opening ' + S.name + '…');
    tick().then(function () {
      if (type !== 'zip') return type;
      return zipOpen().then(sniffZip);
    }).then(function (t) {
      S.type = t;
      if (!RENDER[t]) throw new Error(t === 'unknown' ? 'Vanta Docs does not know this kind of file.' : 'This kind of file is not supported yet.');
      return RENDER[t]();
    }).then(function () {
      statusBox.hidden = true;
      S.bytes = S.type === 'docx' ? S.bytes : null; // Word files are kept to switch between reading and page layout
      Host.ready(JSON.stringify({
        type: S.type, label: LABEL[S.type] || '', pages: S.pages,
        layouts: S.type === 'docx', findInPage: S.type !== 'pdf' && S.type !== 'image' && S.type !== 'html'
      }));
      if (S.pages) Host.page(1, S.pages);
    }).catch(function (e) {
      var m = e && e.message ? e.message : String(e);
      if (e && e.name === 'PasswordException') return;
      if (/password|encrypt/i.test(m)) m = 'This file is locked with a password, which is not supported for this kind of file yet.';
      else if (e && (e.name === 'InvalidPDFException' || /corrupt|central directory|invalid|unexpected|zip/i.test(m))) m = 'The file looks damaged or incomplete.';
      fail(m);
    });
  }

  // Tapping an empty spot shows or hides the app's bars.
  var down = null;
  document.addEventListener('touchstart', function (e) {
    down = e.touches.length === 1 ? { x: e.touches[0].clientX, y: e.touches[0].clientY, t: Date.now() } : null;
  }, { passive: true });
  document.addEventListener('touchend', function (e) {
    if (!down || Date.now() - down.t > 300) return;
    var t = e.changedTouches[0];
    if (Math.abs(t.clientX - down.x) > 10 || Math.abs(t.clientY - down.y) > 10) return;
    if (e.target.closest && e.target.closest('a,button,#tabs')) return;
    if (String(window.getSelection())) return;
    Host.tap();
  }, { passive: true });

  // ------------------------------------------------------------------ what the app can ask for

  window.V = {
    open: open,
    password: function (pw) {
      if (!P.passwordCb) return;
      statusBox.hidden = false;
      var cb = P.passwordCb;
      P.passwordCb = null;
      cb(pw);
    },
    goto: function (n) {
      if (S.type === 'pdf') go(n);
      else if (S.type === 'docx') goSection('section.docx', n);
      else if (S.type === 'pptx') goSection(doc.querySelector('.slide') ? '.slide' : '.pptx-preview-slide-wrapper', n);
      else if (S.type === 'odp') goSection('.slide', n);
    },
    step: function (d) {
      if (!S.pages) { window.scrollBy(0, d * window.innerHeight * 0.85); return; }
      window.V.goto((S.type === 'pdf' ? P.current : (S.current || 1)) + d);
    },
    scroll: function (dy) { window.scrollBy(0, dy * window.innerHeight); },
    pan: function (dx) {
      var g = doc.querySelector('.grid');
      if (g && g.scrollWidth > g.clientWidth) g.scrollBy(dx * g.clientWidth * 0.5, 0);
      else window.scrollBy(dx * window.innerWidth * 0.5, 0);
    },
    dark: function (on) {
      S.dark = !!on;
      document.documentElement.classList.toggle('dark', S.dark);
    },
    layout: function (reading) {
      if (S.type !== 'docx' || S.reading === !!reading) return;
      S.reading = !!reading;
      statusBox.hidden = false;
      say('Changing layout…');
      tick().then(renderDocx).then(function () {
        statusBox.hidden = true;
        window.scrollTo(0, 0);
        Host.ready(JSON.stringify({ type: 'docx', label: 'Word', pages: S.pages, layouts: true, findInPage: true }));
        if (S.pages) Host.page(1, S.pages);
      }, function (e) { fail(String(e && e.message || e)); });
    },
    find: function (q) {
      if (S.type !== 'pdf') return;
      if (!q) { P.query = ''; P.hits = []; P.pages.forEach(function (p) { if (p.state === 2) markHits(p); }); return; }
      findPdf(q);
    },
    findStep: function (d) {
      if (S.type !== 'pdf' || !P.hits.length) return;
      P.hit = (P.hit + d + P.hits.length) % P.hits.length;
      go(P.hits[P.hit]);
      Host.found(JSON.stringify({ query: P.query, total: P.hits.length, index: P.hit, page: P.hits[P.hit] }));
    },
    tab: function (d) {
      var all = tabs.querySelectorAll('button');
      for (var i = 0; i < all.length; i++) {
        if (all[i].className === 'on') { var t = all[(i + d + all.length) % all.length]; t.click(); t.scrollIntoView({ inline: 'center', block: 'nearest' }); return; }
      }
    }
  };

  if (Host) open();
})();
