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
  var currentSlide = null;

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
    setText('dateMasehi', s.date.masehi);
    setText('dateHijri', s.date.hijri);

    renderPrayers(s);
    renderNext(s);
    renderTicker(s.runningText || '');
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

  function renderTicker(text) {
    if (text === tickerValue) return;
    tickerValue = text;
    var el = $('tickerText');
    el.textContent = text;
    var dur = Math.max(18, Math.round(text.length * 0.22));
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

  function nextSlide() {
    clearTimeout(slideTimer);
    var box = $('slides');
    if (!mediaList.length) {
      if (currentSlide) { box.removeChild(currentSlide); currentSlide = null; }
      return;
    }
    slideIndex = (slideIndex + 1) % mediaList.length;
    var item = mediaList[slideIndex];
    var el;
    if (item.type === 'video') {
      el = document.createElement('video');
      el.src = item.url;
      el.autoplay = true;
      el.muted = !(state && state.settings.videoSound);
      el.playsInline = true;
      el.onended = nextSlide;
      el.onerror = function () { slideTimer = setTimeout(nextSlide, 2000); };
      // pengaman: video terlalu panjang / macet
      slideTimer = setTimeout(nextSlide, (item.durationSec > 0 ? item.durationSec : 600) * 1000);
    } else {
      el = document.createElement('img');
      el.src = item.url;
      var dur = item.durationSec > 0 ? item.durationSec : (state ? state.settings.slideDurationSec : 10);
      slideTimer = setTimeout(nextSlide, Math.max(3, dur) * 1000);
    }
    el.className = 'slide';
    box.appendChild(el);
    var old = currentSlide;
    currentSlide = el;
    requestAnimationFrame(function () { el.classList.add('show'); });
    if (old) {
      old.classList.remove('show');
      setTimeout(function () {
        if (old.tagName === 'VIDEO') { old.pause(); old.removeAttribute('src'); old.load(); }
        if (old.parentNode) old.parentNode.removeChild(old);
      }, 1100);
    }
    if (mediaList.length === 1 && item.type === 'video') el.loop = true;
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
