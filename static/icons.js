(function(){
  const stroke = 'stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" fill="none"';
  const icons = {
    user: `<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="8" r="4" ${stroke}></circle><path d="M4 20c1.8-3.2 5-5 8-5s6.2 1.8 8 5" ${stroke}></path></svg>`,
    'user-plus': `<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="9" cy="8" r="4" ${stroke}></circle><path d="M3 20c1.6-2.8 4.4-4.5 7-4.5M16 11v6M19 14h-6" ${stroke}></path></svg>`,
    copy: `<svg viewBox="0 0 24 24" aria-hidden="true"><rect x="9" y="9" width="11" height="11" rx="2" ${stroke}></rect><path d="M5 15H4a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2h9a2 2 0 0 1 2 2v1" ${stroke}></path></svg>`,
    link: `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71" ${stroke}></path><path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71" ${stroke}></path></svg>`,
    share: `<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="18" cy="5" r="2" ${stroke}></circle><circle cx="6" cy="12" r="2" ${stroke}></circle><circle cx="18" cy="19" r="2" ${stroke}></circle><path d="M8.59 13.51l6.83 3.98M15.41 6.51l-6.82 3.98" ${stroke}></path></svg>`,
    'stop-circle': `<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="9" ${stroke}></circle><rect x="9" y="9" width="6" height="6" rx="1" ${stroke}></rect></svg>`,
    check: `<svg viewBox="0 0 24 24" aria-hidden="true"><polyline points="20 6 9 17 4 12" ${stroke}></polyline></svg>`,
    upload: `<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M17 8l-5-5-5 5M12 3v12" ${stroke}></path></svg>`,
    plus: `<svg viewBox="0 0 24 24" aria-hidden="true"><line x1="12" y1="5" x2="12" y2="19" ${stroke}></line><line x1="5" y1="12" x2="19" y2="12" ${stroke}></line></svg>`,
    search: `<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="11" cy="11" r="7" ${stroke}></circle><line x1="21" y1="21" x2="16.65" y2="16.65" ${stroke}></line></svg>`,
    settings: `<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="3" ${stroke}></circle><path d="M19.4 15a1.65 1.65 0 0 0 .33 1.82l.06.06a2 2 0 0 1-2.83 2.83l-.06-.06a1.65 1.65 0 0 0-1.82-.33 1.65 1.65 0 0 0-1 1.51V21a2 2 0 0 1-4 0v-.09a1.65 1.65 0 0 0-1-1.51 1.65 1.65 0 0 0-1.82.33l-.06.06a2 2 0 0 1-2.83-2.83l.06-.06a1.65 1.65 0 0 0 .33-1.82 1.65 1.65 0 0 0-1.51-1H3a2 2 0 0 1 0-4h.09a1.65 1.65 0 0 0 1.51-1 1.65 1.65 0 0 0-.33-1.82l-.06-.06a2 2 0 0 1 2.83-2.83l.06.06a1.65 1.65 0 0 0 1.82.33h0a1.65 1.65 0 0 0 1-1.51V3a2 2 0 0 1 4 0v.09a1.65 1.65 0 0 0 1 1.51h0a1.65 1.65 0 0 0 1.82-.33l.06-.06a2 2 0 0 1 2.83 2.83l-.06.06a1.65 1.65 0 0 0-.33 1.82v0a1.65 1.65 0 0 0 1.51 1H21a2 2 0 0 1 0 4h-.09a1.65 1.65 0 0 0-1.51 1z" ${stroke}></path></svg>`,
    alert: `<svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="12" cy="12" r="9" ${stroke}></circle><line x1="12" y1="8" x2="12" y2="13" ${stroke}></line><circle cx="12" cy="16" r="1" ${stroke}></circle></svg>`
  };
  window.ICONS = {
    get: (name) => icons[name] || '',
    inject: (el, name) => { if (!el) return; el.innerHTML = icons[name] || ''; }
  };
})();
