/*
 * Template bawaan Jam Masjid.
 * Aplikasi TV memanggil window.jmUpdate(state) setiap detik.
 * Lihat docs/TEMPLATE_API.md untuk isi "state".
 */
(function () {
  'use strict';

  var $ = function (id) { return document.getElementById(id); };
  var state = null;
  var prayersKey = '';
  var tickerValue = null;
  var mediaKey = '';
  var mediaList = [];
  var slideIndex = -1;
  var slideTimer = null;
  var shownSlide = null;    // slide yang sedang tampil
  var pendingSlide = null;  // slide berikutnya yang masih dimuat
  var logoValue = null;

  function pad(n) { return (n < 10 ? '0' : '') + n; }

  function fmtDuration(sec) {
    sec = Math.max(0, Math.floor(sec));
    var h = Math.floor(sec / 3600), m = Math.floor((sec % 3600) / 60), s = sec % 60;
    return h > 0 ? h + ':' + pad(m) + ':' + pad(s) : pad(m) + ':' + pad(s);
  }

  function setText(id, value) {
    var el = $(id);
    if (el && el.textContent !== value) el.textContent = value;
  }

  // ------------------------------------------------------------ render utama
  window.jmUpdate = function (s) {
    state = s;
    try { render(); } catch (e) { log('render error: ' + e); }
  };

  function render() {
    var s = state;
    var hms = (s.clock || '00:00:00').split(':');
    setText('clockHM', hms[0] + ':' + hms[1]);
    setText('clockS', hms[2]);

    setText('masjidName', s.masjid.name);
    setText('masjidAddress', s.masjid.address);
    renderLogo(s.masjid.logo || '');
    setText('dateMasehi', s.date.masehi);
    setText('dateHijri', s.date.hijri);

    renderPrayers(s);
    renderNext(s);
    renderTicker(Array.isArray(s.runningTexts) ? s.runningTexts : (s.runningText ? [s.runningText] : []));
    renderPhase(s);
    updateMedia(s);
  }

  function renderPrayers(s) {
    var key = JSON.stringify(s.prayers.map(function (p) { return p.key + p.name + p.time; }));
    if (key !== prayersKey) {
      prayersKey = key;
      var box = $('prayers');
      box.innerHTML = '';
      s.prayers.forEach(function (p) {
        var d = document.createElement('div');
        d.className = 'prayer' + (p.wajib ? '' : ' sunnah');
        d.setAttribute('data-key', p.key);
        d.innerHTML = '<div class="p-name"></div><div class="p-time"></div>';
        d.children[0].textContent = p.name;
        d.children[1].textContent = p.time;
        box.appendChild(d);
      });
    }
    var cards = $('prayers').children;
    for (var i = 0; i < cards.length; i++) {
      var isNext = cards[i].getAttribute('data-key') === s.next.key && s.next.remainingSec < 12 * 3600;
      cards[i].classList.toggle('next', isNext);
    }
  }

  function renderNext(s) {
    setText('nextName', s.next.name);
    setText('nextTime', s.next.time);
    setText('nextCountdown', '-' + fmtDuration(s.next.remainingSec));
  }

  // Logo tampil di kiri nama masjid hanya jika sudah di-upload
  function renderLogo(url) {
    if (url === logoValue) return;
    logoValue = url;
    var img = $('masjidLogo');
    if (!url) { img.hidden = true; img.removeAttribute('src'); return; }
    img.onload = function () { img.hidden = false; };
    img.onerror = function () { img.hidden = true; };
    img.src = url;
  }

  // Teks berjalan: daftar teks, ditampilkan berurutan dengan pemisah ornamen
  function renderTicker(list) {
    var key = JSON.stringify(list);
    if (key === tickerValue) return;
    tickerValue = key;
    var el = $('tickerText');
    el.innerHTML = '';
    var totalLen = 0;
    list.forEach(function (t, i) {
      if (i > 0) {
        var sep = document.createElement('span');
        sep.className = 'ticker-sep';
        sep.textContent = '۞';
        el.appendChild(sep);
      }
      var span = document.createElement('span');
      span.textContent = t;
      el.appendChild(span);
      totalLen += t.length + 6;
    });
    var dur = Math.max(18, Math.round(totalLen * 0.22));
    el.style.animation = 'none';
    void el.offsetWidth; // restart animasi
    el.style.animation = 'ticker ' + dur + 's linear infinite';
  }

  function renderPhase(s) {
    var ph = s.phase || { mode: 'normal' };
    var box = $('phase');
    box.classList.remove('adzan', 'iqamah', 'sholat');
    if (ph.mode === 'normal') { box.classList.add('hidden'); return; }
    box.classList.remove('hidden');
    box.classList.add(ph.mode);

    if (ph.mode === 'adzan') {
      setText('phaseTitle', 'ADZAN');
      setText('phaseSub', 'Waktu sholat ' + ph.prayerName + ' telah tiba');
      setText('phaseCount', fmtDuration(ph.remainingSec));
      setText('phaseNote', 'Mari jawab adzan dan berdoa setelahnya');
    } else if (ph.mode === 'iqamah') {
      setText('phaseTitle', 'IQAMAH');
      setText('phaseSub', 'Menjelang iqamah sholat ' + ph.prayerName);
      setText('phaseCount', fmtDuration(ph.remainingSec));
      setText('phaseNote', 'Luruskan dan rapatkan shaf. Matikan HP Anda.');
    } else {
      var hms = (s.clock || '').split(':');
      setText('phaseTitle', ph.isJumat ? 'KHUTBAH & SHOLAT JUMAT' : 'SHOLAT ' + (ph.prayerName || '').toUpperCase());
      setText('phaseSub', ph.isJumat ? 'Mohon tidak berbicara saat khatib berkhutbah' : 'Sholat sedang berlangsung');
      setText('phaseCount', hms[0] + ':' + hms[1]);
      setText('phaseNote', '');
    }
  }

  // ------------------------------------------------------------ slideshow
  function updateMedia(s) {
    var key = JSON.stringify(s.media) + '|' + s.settings.slideDurationSec;
    if (key === mediaKey) return;
    mediaKey = key;
    mediaList = s.media || [];
    slideIndex = -1;
    $('slidesEmpty').style.display = mediaList.length ? 'none' : 'flex';
    nextSlide();
  }

  // Video: transisi lembut. Gambar: animasi acak (tidak sama dua kali berturut-turut).
  var IMAGE_FX = ['fade', 'slide-left', 'slide-right', 'slide-up', 'slide-down', 'zoom-in',
                  'zoom-out', 'flip', 'blur', 'rotate', 'wipe', 'circle'];
  var FX_MS = 1700;
  var lastFx = '';

  function pickImageFx() {
    var fx;
    do { fx = IMAGE_FX[Math.floor(Math.random() * IMAGE_FX.length)]; } while (fx === lastFx);
    lastFx = fx;
    return fx;
  }

  function removeSlide(el) {
    if (!el) return;
    if (el.tagName === 'VIDEO') { el.pause(); el.removeAttribute('src'); el.load(); }
    if (el.parentNode) el.parentNode.removeChild(el);
  }

  function nextSlide() {
    clearTimeout(slideTimer);
    removeSlide(pendingSlide);
    pendingSlide = null;
    if (!mediaList.length) {
      removeSlide(shownSlide);
      shownSlide = null;
      return;
    }
    slideIndex = (slideIndex + 1) % mediaList.length;
    var item = mediaList[slideIndex];
    // hanya 1 media dan sudah tampil: tidak perlu transisi ke dirinya sendiri
    if (mediaList.length === 1 && shownSlide && shownSlide.getAttribute('data-id') === item.id) return;

    var isVideo = item.type === 'video';
    var fx = isVideo ? 'soft' : pickImageFx();
    var el = document.createElement(isVideo ? 'video' : 'img');
    el.className = 'slide';
    el.setAttribute('data-id', item.id);
    pendingSlide = el;

    var started = false;
    function start() {
      if (started || pendingSlide !== el) return;
      started = true;
      clearTimeout(slideTimer);
      pendingSlide = null;
      var old = shownSlide;
      shownSlide = el;

      el.classList.add('fx-' + fx + '-in');
      el.addEventListener('animationend', function done(e) {
        if (e.target !== el) return;
        el.removeEventListener('animationend', done);
        if (shownSlide === el) el.className = 'slide show';
      });
      if (old) {
        old.className = 'slide show fx-' + fx + '-out';
        setTimeout(function () { removeSlide(old); }, FX_MS + 100);
      }

      if (isVideo) {
        el.play().catch(function () { });
        // pengaman: video terlalu panjang / macet
        slideTimer = setTimeout(nextSlide, (item.durationSec > 0 ? item.durationSec : 600) * 1000);
      } else {
        var dur = item.durationSec > 0 ? item.durationSec : (state ? state.settings.slideDurationSec : 10);
        slideTimer = setTimeout(nextSlide, Math.max(3, dur) * 1000);
      }
    }

    if (isVideo) {
      el.muted = !(state && state.settings.videoSound);
      el.playsInline = true;
      el.preload = 'auto';
      if (mediaList.length === 1) el.loop = true;
      el.onended = function () { if (shownSlide === el) nextSlide(); };
      el.onerror = function () {
        if (pendingSlide === el || shownSlide === el) { clearTimeout(slideTimer); slideTimer = setTimeout(nextSlide, 2000); }
      };
      el.addEventListener('loadeddata', start);   // mulai transisi setelah frame pertama siap
      el.src = item.url;
    } else {
      el.onload = start;
      el.onerror = function () { if (pendingSlide === el) { clearTimeout(slideTimer); slideTimer = setTimeout(nextSlide, 2000); } };
      el.src = item.url;
    }
    $('slides').appendChild(el);
    // pengaman: jika media lambat dimuat, tetap ditampilkan
    slideTimer = setTimeout(start, 4000);
  }

  // ------------------------------------------------------------ mulai
  function log(m) { try { JamMasjidNative.log(String(m)); } catch (e) { } }

  try {
    window.jmUpdate(JSON.parse(JamMasjidNative.getState()));
    JamMasjidNative.ready();
  } catch (e) {
    // dibuka di browser biasa (pratinjau) -> pakai data contoh
    if (window.JM_DEMO_STATE) window.jmUpdate(window.JM_DEMO_STATE);
  }
})();
