'use strict';
for (const gallery of document.querySelectorAll('.gallery')) {
  const shot = gallery.querySelector('.shot');
  const image = shot.querySelector('img');
  const tabs = gallery.querySelectorAll('.rail a');
  for (const tab of tabs) {
    tab.addEventListener('click', event => {
      if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
      event.preventDefault();
      for (const item of tabs) item.removeAttribute('aria-current');
      tab.setAttribute('aria-current', 'true');
      shot.href = tab.href;
      image.src = tab.href;
      image.alt = tab.dataset.caption;
      gallery.querySelector('figcaption').textContent = image.alt;
    });
  }
}
const viewer = document.querySelector('dialog');
if (typeof viewer.showModal === 'function') {
  for (const shot of document.querySelectorAll('.shot')) {
    shot.addEventListener('click', event => {
      if (event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
      event.preventDefault();
      const image = viewer.querySelector('img');
      image.src = shot.href;
      image.alt = shot.querySelector('img').alt;
      viewer.querySelector('p').textContent = image.alt;
      viewer.showModal();
    });
  }
  viewer.addEventListener('click', event => {
    if (event.target === viewer || event.target.closest('button')) viewer.close();
  });
}
const links = [...document.querySelectorAll('#toc a')];
const sections = links.map(link => document.querySelector(link.hash));
let active;
function updateLocation() {
  let current = 0;
  const height = window.innerHeight;
  for (let i = 1; i < sections.length; i++) {
    if (sections[i].getBoundingClientRect().top <= height * .3) current = i;
  }
  if (document.documentElement.scrollHeight - window.scrollY <= height + 2) current = sections.length - 1;
  if (active === links[current]) return;
  if (active) active.removeAttribute('aria-current');
  active = links[current];
  active.setAttribute('aria-current', 'location');
  const rail = active.parentElement;
  if (rail.scrollWidth > rail.clientWidth) rail.scrollLeft = active.offsetLeft - (rail.clientWidth - active.offsetWidth) / 2;
}
window.addEventListener('scroll', updateLocation, {passive:true});
window.addEventListener('resize', updateLocation);
updateLocation();
