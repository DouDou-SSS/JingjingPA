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
    clearInterval(clockTimer);
    clockTimer = 0;
    stacked = vertical !== false;
    document.body.classList.toggle('whale-idle', visible);
    if (visible) {
      whaleTick();
      clockTimer = setInterval(whaleTick, 1000);
    }
  };
  var base = 'rest', current = 'rest', active = false;
  var failed = Object.create(null);
  var profile;

  // Match the editor's foot anchor on the 576 px source canvas. Changing
  // the loop scale leaves that point still, including the timed working pose.
  function place() {
    if (!profile) return;
    var avatar = profile.items.avatar;
    var side = avatar.scale * profile.poseScales[current] / 100;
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

  character.addEventListener('load', place);
  character.addEventListener('error', function () {
    var src = character.getAttribute('src');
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
    show(base);
  };
  document.addEventListener('visibilitychange', function () { show(base); });
}());
