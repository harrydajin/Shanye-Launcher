(() => {
  'use strict';
  const get = (sel, node = document) => node.querySelector(sel);
  const all = (sel, node = document) => Array.from(node.querySelectorAll(sel));
  const menu = get('.menu');
  const nav = get('#nav');
  function menuState(open) {
    menu.setAttribute('aria-expanded', String(open));
    nav.classList.toggle('visible', open);
    get('use', menu).setAttribute('href', open ? '#close' : '#menu');
  }
  menu.onclick = () => menuState(!nav.classList.contains('visible'));
  document.addEventListener('click', event => {
    if (!menu.contains(event.target)) menuState(false);
  });
  document.addEventListener('keydown', event => {
    if (event.key === 'Escape' && nav.classList.contains('visible')) {
      menuState(false);
      menu.focus();
    }
  });

  const device = get('.device');
  const viewer = get('#viewer');
  const dots = all('.dots button');
  let galleryIndex = 0;
  function slide(index) {
    galleryIndex = (index + dots.length) % dots.length;
    dots.forEach((dot, i) => dot.setAttribute('aria-pressed', String(i === galleryIndex)));
    const dot = dots[galleryIndex];
    const label = dot.getAttribute('aria-label');
    device.setAttribute('aria-label', '放大' + label + '实测截图');
    get('#screen').src = 'images/' + dot.dataset.image + '.png';
    get('#screen').alt = dot.dataset.alt;
    get('#viewer img').src = get('#screen').src;
    get('#viewer img').alt = dot.dataset.alt;
    get('.caption span').textContent = label + ' · ' + (galleryIndex + 1) + ' / ' + dots.length;
  }
  dots.forEach((dot, i) => { dot.onclick = () => slide(i); });
  all('[data-step]').forEach(b => { b.onclick = () => slide(galleryIndex + Number(b.dataset.step)); });
  for (const box of [get('.showcase'), viewer]) {
    box.addEventListener('keydown', e => {
      if (e.key !== 'ArrowLeft' && e.key !== 'ArrowRight') return;
      e.preventDefault();
      slide(galleryIndex + (e.key === 'ArrowLeft' ? -1 : 1));
      if (dots.includes(e.target)) dots[galleryIndex].focus();
    });
  }
  for (const surface of [device, get('#viewer img')]) {
    let start;
    surface.addEventListener('touchstart', e => {
      start = e.touches.length === 1 ? e.touches[0] : null;
    }, {passive:true});
    surface.addEventListener('touchend', e => {
      if (!start) return;
      const dx = e.changedTouches[0].clientX - start.clientX;
      const dy = e.changedTouches[0].clientY - start.clientY;
      if (Math.abs(dx) > 42 && Math.abs(dx) > Math.abs(dy) * 1.4) {
        if (e.cancelable) e.preventDefault();
        slide(galleryIndex + (dx < 0 ? 1 : -1));
      }
      start = null;
    }, {passive:false});
  }
  slide(0);
  all('[data-open]').forEach(btn => {
    btn.onclick = () => {
      const dialog = document.getElementById(btn.dataset.open);
      if (dialog.showModal) dialog.showModal();
      else {
        dialog.setAttribute('open', '');
        dialog.setAttribute('role','dialog');
        get('.close', dialog).focus();
      }
      dialog.scrollTop = 0;
    };
  });
  all('dialog').forEach(dialog => {
    const close = () => dialog.close ? dialog.close() : dialog.removeAttribute('open');
    get('.close', dialog).onclick = close;
    dialog.addEventListener('click', event => {
      if (event.target !== dialog) return;
      const rect = dialog.getBoundingClientRect();
      if (event.clientX < rect.left || event.clientX > rect.right ||
          event.clientY < rect.top || event.clientY > rect.bottom) close();
    });
  });

  const release = window.SHANYE_RELEASE;
  if (!release) {
    const fallback = 'https://cnb.cool/shanye-launcher/Shanye-Launcher/-/blob/main/docs/download.md';
    all('a[data-file]').forEach(a => { a.href = fallback; });
    all('.source, .version, [data-open="notes"], .actions small').forEach(el => el.remove());
    all('[data-open="more"]').forEach(b => { b.onclick = () => location.assign(fallback); });
    return;
  }
  const {tag, notes, files} = release;
  all('[data-tag]').forEach(n => { n.textContent = tag; });
  for (const text of notes) {
    const li = document.createElement('li');
    const heading = /^\*\*([^*]+)\*\*(.*)$/u.exec(text);
    if (heading) {
      const label = document.createElement('strong');
      label.textContent = heading[1];
      li.append(label, heading[2]);
    } else {
      li.textContent = text;
    }
    get('#notes ul').appendChild(li);
  }
  all('[data-list]').forEach(group => {
    for (const id of group.dataset.list.split(' ')) {
      const file = files[id];
      const link = document.createElement('a');
      link.dataset.file = id;
      const name = document.createElement('span');
      name.textContent = file.name;
      const size = document.createElement('small');
      size.textContent = file.size;
      link.append(name, size, get('.primary svg').cloneNode(true));
      group.appendChild(link);
    }
  });
  all('[data-app], .actions a').forEach(item => {
    const file = files[item.dataset.app || item.dataset.file];
    const version = get('[data-version]', item);
    if (version) version.textContent = 'v' + file.version;
    get('[data-size]', item).textContent = file.size;
  });
  const toast = get('.toast');
  let dismiss;
  function setSource(source, announce) {
    const provider = source === 'github' ? 'GitHub' : 'CNB 国内';
    all('[data-source]').forEach(btn => {
      btn.setAttribute('aria-pressed', String(btn.dataset.source === source));
    });
    all('a[data-file]').forEach(a => {
      const file = files[a.dataset.file];
      a.href = file[source];
      a.title = provider + ' · ' + file.name + ' · ' + file.size;
      a.setAttribute('aria-label', '从 ' + provider + ' 下载' + file.name + '，' + file.size);
    });
    if (announce && !get('dialog[open]')) {
      clearTimeout(dismiss);
      toast.textContent = '全部下载已切换到 ' + provider;
      toast.classList.add('on');
      dismiss = setTimeout(() => toast.classList.remove('on'), 2200);
    }
  }
  all('[data-source]').forEach(btn => { btn.onclick = () => setSource(btn.dataset.source, true); });
  setSource('cnb', false);
})();
