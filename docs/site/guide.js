(() => {
  'use strict';
  const stage = document.getElementById('screen');
  if (stage && stage.classList.contains('screen')) {
    const labels = {
      pane: stage.getAttribute('aria-label'),
      full: '全屏示意，路线占满整个屏幕，覆盖桌面卡片',
      home: '原桌面，只有时钟、快捷入口和桌面卡片'
    };
    const bar = document.querySelector('.switch');
    bar.hidden = false;
    const controls = bar.querySelectorAll('button');
    controls.forEach(btn => btn.addEventListener('click', () => {
      stage.dataset.mode = btn.dataset.mode;
      stage.setAttribute('aria-label', labels[btn.dataset.mode]);
      controls.forEach(control => control.setAttribute('aria-pressed', String(control === btn)));
    }));

    function openTopic(hash) {
      const topic = document.getElementById(hash.slice(1));
      if (!topic || topic.tagName !== 'DETAILS') return;
      topic.open = true;
      requestAnimationFrame(() => topic.scrollIntoView({block:'start'}));
    }
    document.querySelectorAll('a[href^="#"]').forEach(a => a.addEventListener('click', () => openTopic(a.hash)));
    window.addEventListener('hashchange', () => openTopic(location.hash));
    if (location.hash) openTopic(location.hash);
  }

  // Ordinary image links remain usable on older browsers without dialog support.
  const viewer = document.createElement('dialog');
  if (!viewer.showModal) return;
  viewer.className = 'shot-dialog';
  viewer.setAttribute('aria-labelledby', 'shot-title');
  viewer.innerHTML = '<section><strong id="shot-title"></strong><button type="button" aria-pressed="false">实际大小</button><a target="_blank" rel="noopener">看原图 ↗</a><button type="button" autofocus>关闭</button></section><div class="shot-body"></div>';
  document.body.appendChild(viewer);
  const body = viewer.querySelector('.shot-body');
  const [zoom, close] = viewer.querySelectorAll('button');
  function scale(big) {
    body.classList.toggle('zoomed', big);
    zoom.setAttribute('aria-pressed', String(big));
    zoom.textContent = big ? '适应屏幕' : '实际大小';
    const focus = body.querySelector('i') || body.querySelector('img');
    const area = body.getBoundingClientRect();
    const box = focus.getBoundingClientRect();
    body.scrollLeft += box.left - area.left + (box.width - area.width) / 2;
    body.scrollTop += box.top - area.top + (box.height - area.height) / 2;
  }
  zoom.onclick = () => scale(!body.classList.contains('zoomed'));
  close.onclick = () => viewer.close();
  body.onclick = () => zoom.click();
  viewer.addEventListener('click', e => {
    if (e.target !== viewer) return;
    const rect = viewer.getBoundingClientRect();
    if (e.clientX < rect.left || e.clientX > rect.right || e.clientY < rect.top || e.clientY > rect.bottom) viewer.close();
  });
  viewer.addEventListener('close', () => { body.textContent = ''; });
  document.querySelectorAll('a.guide-shot').forEach(link => link.addEventListener('click', e => {
    if (e.button || e.ctrlKey || e.metaKey || e.shiftKey || e.altKey) return;
    e.preventDefault();
    viewer.querySelector('strong').textContent = link.querySelector('small').textContent;
    viewer.querySelector('a').href = link.href;
    const frame = document.createElement('div');
    frame.className = 'guide-shot';
    frame.appendChild(link.querySelector('span').cloneNode(true));
    frame.querySelector('img').loading = 'eager';
    body.textContent = '';
    body.appendChild(frame);
    viewer.showModal();
    scale(false);
  }));
})();
