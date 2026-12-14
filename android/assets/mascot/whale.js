(function () {
  'use strict';
  var character = document.getElementById('character');
  var motions = {REST: 'rest', GREETING: 'greeting', LISTENING: 'listening', WAITING: 'waiting', WORKING: 'working'};
  var replies = {HAPPY: 'happy', GENTLE: 'gentle', NEUTRAL: 'speaking'};
  var clockTimer = 0, stacked = true;
  function whaleTick() {
    if (profile) window.drawWhaleClock(profile, stacked);
  }
  window.paClock = function (visible, vertical) {
    var changed = inClock !== !!visible;
    inClock = !!visible;
    clearInterval(clockTimer);
    clockTimer = 0;
    stacked = vertical !== false;
    document.body.classList.toggle('whale-idle', visible);
    if (visible) {
      whaleTick();
      clockTimer = setInterval(whaleTick, 1000);
    }
    if (changed) resumeBase();
  };
  var base = 'rest', current = 'rest', active = false;
  var failed = Object.create(null);
  var profile;
  var clips = window.paIdleClips || {};
  var inClock = false, idleTimer = 0, deck = [], last = '';
  var reduced = window.matchMedia('(prefers-reduced-motion: reduce)');

  function canPlayIdle() {
    return base === 'rest' && inClock && active && !document.hidden && !reduced.matches;
  }
  function drawClip() {
    if (!deck.length) {
      deck = Object.keys(clips).filter(function (name) { return !failed[name]; });
      for (var i = deck.length - 1; i > 0; --i) {
        var j = Math.floor(Math.random() * (i + 1));
        var temp = deck[i]; deck[i] = deck[j]; deck[j] = temp;
      }
      if (deck.length > 1 && deck[deck.length - 1] === last) deck.unshift(deck.pop());
    }
    last = deck.pop();
    return last;
  }
  // One decoder, one timer. Android can interrupt a story at any point.
  function resumeBase() {
    clearTimeout(idleTimer);
    show(base);
    if (!canPlayIdle()) return;
    idleTimer = setTimeout(function () {
      if (!canPlayIdle()) return;
      var next = drawClip();
      if (!next) return;
      show(next);
      // Failed or unusually slow decodes must never leave the character stuck.
      idleTimer = setTimeout(resumeBase, clips[next][1] + 1800);
    }, 3200 + Math.floor(Math.random() * 2800));
  }
  if (reduced.addListener) reduced.addListener(resumeBase);

  // Match the editor's foot anchor on the 576 px source canvas. Changing
  // the loop scale leaves that point still, including the timed working pose.
  function place() {
    if (!profile) return;
    var avatar = profile.items.avatar;
    var side = avatar.scale * (profile.poseScales[current] || 100) / 100;
    var style = character.style;
    style.position = 'absolute';
    style.left = (100 * avatar.x / profile.width) + '%';
    style.top = (100 * avatar.y / profile.height + (avatar.scale-side)*(533/576-0.5)) + '%';
    style.width = style.height = side + 'vh';
    style.transform = 'translate(-50%, -50%)';
  }
  window.paSetLayout = function (data) {
    profile = data;
    if (clockTimer) whaleTick();
    place();
    return true;
  };

  function show(name) {
    current = name;
    var play = active && !document.hidden && !failed[name];
    var src = 'whale/' + name + (play ? '' : '-still') + '.webp';
    if (character.getAttribute('src') !== src) character.setAttribute('src', src);
  }

  character.addEventListener('load', function () {
    place();
    if (clips[current] && canPlayIdle()) {
      clearTimeout(idleTimer);
      idleTimer = setTimeout(resumeBase, clips[current][1]);
    }
  });
  character.addEventListener('error', function () {
    var src = character.getAttribute('src');
    if (clips[current]) {
      failed[current] = true;
      resumeBase();
      return;
    }
    console.error('Missing mascot asset ' + src);
    if (src === 'whale/rest-still.webp') return;
    if (/-still\.webp$/.test(src)) {
      failed.rest = true;
      show('rest');
    } else {
      failed[current] = true;
      show(current);
    }
  });
  window.paSetCharacter = function (motion, expression, animate) {
    var next = motion === 'SPEAKING' ? (replies[expression] || 'speaking') : (motions[motion] || 'rest');
    if (base === next && active === Boolean(animate)) return;
    active = Boolean(animate);
    base = next;
    resumeBase();
  };
  document.addEventListener('visibilitychange', resumeBase);
}());
