(() => {
  const form = document.querySelector('form');
  const input = form.querySelector('input');
  const items = Array.from(document.querySelectorAll('details'));
  const sections = Array.from(document.querySelectorAll('.handbook section'));
  const result = document.querySelector('#result');
  const defaults = items.map(item => item.open);
  function filter(value) {
    const words = value.toLowerCase().trim().split(/\s+/).filter(Boolean);
    let count = 0;
    items.forEach((item, index) => {
      const context = item.parentElement.querySelector('h2').textContent + item.textContent;
      item.hidden = !words.every(w => context.toLowerCase().includes(w));
      item.open = words.length ? !item.hidden : defaults[index];
      if (!item.hidden) count++;
    });
    sections.forEach(section => {
      section.hidden = section.id !== 'feedback' && !section.querySelector('details:not([hidden])');
    });
    result.hidden = !words.length;
    result.textContent = count ? '找到 ' + count + ' 条相关解答' : '没有匹配的解答，试试更短的关键词。';
  }
  form.hidden = false;
  input.oninput = () => filter(input.value);
  form.onsubmit = e => { e.preventDefault(); filter(input.value); input.blur(); };
  form.onreset = () => filter('');
  document.querySelectorAll('aside a').forEach(a => { a.onclick = () => form.reset(); });
})();
