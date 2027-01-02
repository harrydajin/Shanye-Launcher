(() => {
  const form = document.querySelector('form');
  const input = form.querySelector('input');
  const items = Array.from(document.querySelectorAll('details'));
  const sections = Array.from(document.querySelectorAll('.handbook section'));
  const result = document.querySelector('#result');
  const triage = document.querySelector('.triage');
  const defaults = items.map(item => item.open);
  function filter(value) {
    const words = value.toLowerCase().trim().split(/\s+/).filter(Boolean);
    let count = 0;
    items.forEach((item, index) => {
      const context = item.parentElement.querySelector('h2').textContent + ' ' + item.textContent + ' ' + (item.dataset.keywords || '');
      item.hidden = !words.every(w => context.toLowerCase().includes(w));
      item.open = words.length ? !item.hidden : defaults[index];
      if (!item.hidden) count++;
    });
    sections.forEach(section => {
      section.hidden = section.id !== 'feedback' && !section.querySelector('details:not([hidden])');
    });
    result.hidden = !words.length;
    triage.hidden = words.length > 0;
    result.textContent = count ? '找到 ' + count + ' 条相关解答' : '没有匹配的解答，试试更短的关键词。';
  }
  form.hidden = false;
  input.oninput = () => filter(input.value);
  form.onsubmit = e => { e.preventDefault(); filter(input.value); input.blur(); };
  form.onreset = () => filter('');
  // 从搜索结果、首页和车机二维码进入时，直接展开对应答案。
  function reveal(hash) {
    const target = document.getElementById(hash.slice(1));
    if (!target || !target.closest('.handbook')) return;
    if (input.value) form.reset();
    if (target.tagName === 'DETAILS') target.open = true;
    requestAnimationFrame(() => target.scrollIntoView({ block: 'start' }));
  }
  document.querySelectorAll('a[href^="#"]').forEach(a => {
    a.addEventListener('click', () => reveal(a.hash));
  });
  window.addEventListener('hashchange', () => reveal(location.hash));
  if (location.hash) reveal(location.hash);
})();
