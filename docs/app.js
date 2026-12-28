(() => {
  'use strict';

  const STORAGE_KEY = 'color-scheme';
  const colorMeta = document.querySelector('meta[name="color-scheme"]');
  const themeToggle = document.getElementById('theme-toggle');

  function systemScheme() {
    return matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
  }

  function currentScheme() {
    const content = colorMeta ? colorMeta.content : 'light dark';
    if (content === 'light' || content === 'dark') return content;
    return systemScheme();
  }

  function applyStoredScheme(value) {
    if (!colorMeta) return;
    colorMeta.content = value === 'light' || value === 'dark' ? value : 'light dark';
  }

  if (themeToggle && colorMeta) {
    const commitScheme = () => {
      const target = currentScheme() === 'dark' ? 'light' : 'dark';
      const sys = systemScheme();
      try {
        if (target === sys) {
          localStorage.removeItem(STORAGE_KEY);
          applyStoredScheme('light dark');
        } else {
          localStorage.setItem(STORAGE_KEY, target);
          applyStoredScheme(target);
        }
      } catch (_) {
        applyStoredScheme(target === sys ? 'light dark' : target);
      }
    };

    themeToggle.addEventListener('click', commitScheme);

    window.addEventListener('storage', (event) => {
      if (event.key === STORAGE_KEY) applyStoredScheme(event.newValue);
    });
  }

  // The initial labels and descriptions already live in the HTML.
  const captionTitle = document.getElementById('hero-mode-title');
  const captionDesc = document.getElementById('hero-mode-desc');
  const MODES = {
    card: { title: captionTitle.textContent, desc: captionDesc.textContent },
    classic: {
      title: 'Clásico',
      desc: 'Velocímetro claro, consumo del viaje y accesos rápidos sin recargar la pantalla.'
    },
    performance: {
      title: 'Rendimiento',
      desc: 'Relojes de motor en directo, presión de combustible, marcha y estado del filtro de partículas.'
    },
    freeform: {
      title: 'Freeform',
      desc: 'Tu navegador dentro de la pantalla sin perder la música, el tiempo ni la barra inferior.'
    }
  };

  const heroSection = document.getElementById('inicio');
  const slides = document.querySelectorAll('[data-mode-slide]');

  function bindOptions(selector, select) {
    const buttons = Array.from(document.querySelectorAll(selector));
    function sync(active) {
      for (const button of buttons) {
        const checked = button === active;
        button.setAttribute('aria-checked', String(checked));
        button.tabIndex = checked ? 0 : -1;
      }
    }
    sync(buttons.find(button => button.getAttribute('aria-checked') === 'true'));
    buttons.forEach((button, index) => {
      button.addEventListener('click', () => {
        if (button.tabIndex === 0) return;
        sync(button);
        select(button);
      });
      button.addEventListener('keydown', event => {
        let next;
        switch (event.key) {
          case 'ArrowLeft': case 'ArrowUp': next = (index + buttons.length - 1) % buttons.length; break;
          case 'ArrowRight': case 'ArrowDown': next = (index + 1) % buttons.length; break;
          case 'Home': next = 0; break;
          case 'End': next = buttons.length - 1; break;
          default: return;
        }
        event.preventDefault();
        buttons[next].focus();
        buttons[next].click();
      });
    });
  }

  bindOptions('[data-mode-tab]', button => {
    const mode = button.dataset.modeTab;
    heroSection.dataset.activeMode = mode;
    for (const slide of slides) {
      const active = slide.dataset.modeSlide === mode;
      slide.classList.toggle('is-active', active);
      slide.setAttribute('aria-hidden', String(!active));
    }
    captionTitle.textContent = MODES[mode].title;
    captionDesc.textContent = MODES[mode].desc;
  });

  // Exact 9 theme palettes from ThemeManager.kt
  const LAUNCHER_THEMES = {
    'Light':          { primary: '#E0E5EC', secondary: '#FFFFFF', accent: '#2962FF', light: true },
    'Dark':           { primary: '#0A0A0A', secondary: '#000000', accent: '#FF3366', light: false },
    'Sky Glass':      { primary: '#0A192F', secondary: '#020C1B', accent: '#00E5FF', light: false },
    'Rose Dusk':      { primary: '#2A0A18', secondary: '#1A050F', accent: '#FF2A75', light: false },
    'Arctic Drive':   { primary: '#15232D', secondary: '#0B131A', accent: '#33B5E5', light: false },
    'Emerald Night':  { primary: '#05201A', secondary: '#01100C', accent: '#00E676', light: false },
    'Midnight Drive': { primary: '#1E2124', secondary: '#171A1D', accent: '#FFAB00', light: false },
    'Sport Red':      { primary: '#240808', secondary: '#120303', accent: '#FF3B30', light: false },
    'Cyber Purple':   { primary: '#1A0C2E', secondary: '#0E051B', accent: '#AF52DE', light: false }
  };

  const miniLauncher = document.getElementById('mini-launcher');
  bindOptions('[data-theme]', button => {
    const theme = LAUNCHER_THEMES[button.dataset.theme];
    miniLauncher.style.setProperty('--ml-primary', theme.primary);
    miniLauncher.style.setProperty('--ml-secondary', theme.secondary);
    miniLauncher.style.setProperty('--ml-accent', theme.accent);
    miniLauncher.classList.toggle('is-light-theme', theme.light);
  });

  // Play/Pause control wired directly to the Classic player's main button
  const playToggle = document.getElementById('demo-play-toggle');
  if (playToggle && miniLauncher) {
    playToggle.addEventListener('click', () => {
      const playing = miniLauncher.dataset.playing === 'true';
      miniLauncher.dataset.playing = playing ? 'false' : 'true';
      playToggle.setAttribute('aria-pressed', playing ? 'true' : 'false');
      playToggle.setAttribute(
        'aria-label',
        playing ? 'Reanudar reproducción y animación' : 'Pausar reproducción y animación'
      );
    });
  }

  // Generate 19 precision tick marks along the 180-degree Classic speedometer arc
  const tickGroup = document.getElementById('speed-ticks');
  if (tickGroup) {
    const cx = 140;
    const cy = 140;
    const outerR = 102;
    const ns = 'http://www.w3.org/2000/svg';
    for (let i = 0; i <= 18; i++) {
      const angleRad = Math.PI - (i / 18) * Math.PI;
      const isMajor = i % 3 === 0;
      const innerR = outerR - (isMajor ? 11 : 6);
      const line = document.createElementNS(ns, 'line');
      line.setAttribute('x1', (cx + outerR * Math.cos(angleRad)).toFixed(2));
      line.setAttribute('y1', (cy - outerR * Math.sin(angleRad)).toFixed(2));
      line.setAttribute('x2', (cx + innerR * Math.cos(angleRad)).toFixed(2));
      line.setAttribute('y2', (cy - innerR * Math.sin(angleRad)).toFixed(2));
      line.setAttribute('stroke-width', isMajor ? '2.2' : '1.3');
      tickGroup.appendChild(line);
    }
  }

  // Interactive Classic speedometer needle (0–180 km/h)
  const needle = document.getElementById('tacho-needle');
  const speedValue = document.getElementById('tacho-rpm-value');
  const revBtn = document.getElementById('tacho-rev-btn');
  const idleBtn = document.getElementById('tacho-idle-btn');

  function setSpeed(kmh) {
    const clamped = Math.max(0, Math.min(180, kmh));
    if (needle) needle.style.transform = `rotate(${clamped}deg)`;
    if (speedValue) speedValue.textContent = `${clamped}`;
  }

  if (revBtn) revBtn.addEventListener('click', () => setSpeed(124));
  if (idleBtn) idleBtn.addEventListener('click', () => setSpeed(0));

  // Interactive Classic volume bar
  const volSlider = document.getElementById('demo-volume');
  const muteBtn = document.getElementById('demo-mute-btn');
  const maxVolBtn = document.getElementById('demo-maxvol-btn');
  let prevVolume = 84;

  function applyVolume(value) {
    const v = Math.max(0, Math.min(100, Number(value)));
    if (volSlider) volSlider.value = String(v);
    if (miniLauncher) miniLauncher.style.setProperty('--ml-vol', `${v}%`);
  }

  if (volSlider) {
    volSlider.addEventListener('input', () => {
      const v = Number(volSlider.value);
      if (v > 0) prevVolume = v;
      applyVolume(v);
    });
  }
  if (muteBtn) {
    muteBtn.addEventListener('click', () => {
      const current = volSlider ? Number(volSlider.value) : 0;
      if (current > 0) {
        prevVolume = current;
        applyVolume(0);
      } else {
        applyVolume(prevVolume || 84);
      }
    });
  }
  if (maxVolBtn) {
    maxVolBtn.addEventListener('click', () => {
      prevVolume = 92;
      applyVolume(92);
    });
  }

  // Interactive thermal cadence preview
  const thermalPanel = document.querySelector('.thermal-panel');
  const thermalStatus = document.getElementById('thermal-status-text');
  const THERMAL_LABELS = {
    normal: thermalStatus.textContent,
    warm: 'Cadencia reducida: 20 FPS (~50 ms en efectos decorativos)',
    hot: 'Protección térmica: rotaciones pausadas, refresco bajo demanda'
  };

  bindOptions('[data-thermal]', button => {
    const state = button.dataset.thermal;
    thermalPanel.dataset.thermalState = state;
    thermalStatus.textContent = THERMAL_LABELS[state];
  });

  if ('IntersectionObserver' in window) {
    const visibility = new IntersectionObserver(entries => {
      for (const entry of entries) entry.target.classList.toggle('offscreen', !entry.isIntersecting);
    });
    visibility.observe(miniLauncher);
    visibility.observe(thermalPanel);
  }

  const cards = ['card', 'freeform', 'classic', 'perf'];
  const normal = { label: document.getElementById('sc-card-tag').textContent };
  for (const key of cards) {
    const img = document.getElementById(`sc-${key}-img`);
    normal[key] = {
      src: img.getAttribute('src'),
      alt: img.alt,
      title: document.getElementById(`sc-${key}-btn`).dataset.lightboxTitle,
      desc: document.getElementById(`sc-${key}-desc`).textContent
    };
  }
  const STYLE_GALLERY = {
    normal,
    estilizado: {
      label: 'Estilizado',
      card: {
        src: 'images/dash_tarjetas_estilizado.png',
        alt: 'Salpicadero Tarjetas en estilo Estilizado',
        title: 'Tarjetas — Estilizado',
        desc: 'Acentos, fondos degradados y reflejos del tema activo integrados con el mapa, el radar y la música.'
      },
      freeform: {
        src: 'images/dash_freeform_estilizado.png',
        alt: 'Salpicadero Tarjetas con ventana Freeform en estilo Estilizado',
        title: 'Freeform — Estilizado',
        desc: 'Navegación en ventana flotante con tarjetas estilizadas al color elegido. No es nativo: el launcher te guía para activarlo.'
      },
      classic: {
        src: 'images/dash_clasico_estilizado.png',
        alt: 'Salpicadero Clásico en estilo Estilizado',
        title: 'Clásico — Estilizado',
        desc: 'La misma distribución Clásica con degradados suaves, brillo en el reloj y acento en el velocímetro.'
      },
      perf: {
        src: 'images/dash_rendimiento_estilizado.png',
        alt: 'Salpicadero Rendimiento en estilo Estilizado',
        title: 'Rendimiento — Estilizado',
        desc: 'Diales de motor con iluminación cromática, estado del filtro de partículas y control de viaje.'
      }
    },
    minimalista: {
      label: 'Minimalista',
      card: {
        src: 'images/dash_tarjetas_minimalista.png',
        alt: 'Salpicadero Tarjetas en estilo Minimalista',
        title: 'Tarjetas — Minimalista',
        desc: 'Superficies planas sin brillos ni sombras extra para reducir carga visual y ganar fluidez.'
      },
      freeform: {
        src: 'images/dash_freeform_minimalista.png',
        alt: 'Salpicadero Tarjetas con ventana Freeform en estilo Minimalista',
        title: 'Freeform — Minimalista',
        desc: 'Tu navegador externo en el centro con tarjetas ligeras y controles directos. Requiere activar Freeform siguiendo la guía del launcher.'
      },
      classic: {
        off: {
          src: 'images/dash_clasico_minimalista_sin_obd.png',
          alt: 'Salpicadero Clásico minimalista sin OBD',
          title: 'Clásico Minimalista — Sin OBD',
          desc: 'Velocímetro digital grande, volumen vertical lateral y reproductor inferior despejado.'
        },
        on: {
          src: 'images/dash_clasico_minimalista_obd.gif',
          alt: 'Salpicadero Clásico minimalista con panel OBD de motor y filtro de partículas',
          title: 'Clásico Minimalista — Con OBD',
          desc: 'Tacómetro angular, consumo y panel táctil que desliza entre FAP/Batería y Admisión, Raíl, Barométrica y MAF.'
        }
      },
      perf: {
        src: 'images/dash_rendimiento_minimalista.png',
        alt: 'Salpicadero Rendimiento en estilo Minimalista',
        title: 'Rendimiento — Minimalista',
        desc: 'Los mismos relojes de motor en un solo tono del tema para no cansar la vista de noche.'
      }
    }
  };

  const showcaseGrid = document.getElementById('style-showcase-grid');
  const obdToggle = document.getElementById('classic-obd-toggle');
  const reducedMotion = matchMedia('(prefers-reduced-motion: reduce)');

  function updateCard(key) {
    const { activeStyle, classicObd } = showcaseGrid.dataset;
    const style = STYLE_GALLERY[activeStyle];
    const minimalClassic = key === 'classic' && activeStyle === 'minimalista';
    const data = minimalClassic ? style.classic[classicObd] : style[key];
    const src = minimalClassic && classicObd === 'on' && reducedMotion.matches
      ? 'images/obd_poster.png' : data.src;
    const btn = document.getElementById(`sc-${key}-btn`);
    const img = document.getElementById(`sc-${key}-img`);
    btn.dataset.lightboxSrc = src;
    btn.dataset.lightboxTitle = data.title;
    img.src = src;
    img.alt = data.alt;
    document.getElementById(`sc-${key}-tag`).textContent = style.label;
    document.getElementById(`sc-${key}-desc`).textContent = data.desc;
  }

  bindOptions('[data-style-tab]', button => {
    const style = button.dataset.styleTab;
    showcaseGrid.dataset.activeStyle = style;
    obdToggle.hidden = style !== 'minimalista';
    document.getElementById('sc-classic-tag').hidden = !obdToggle.hidden;
    cards.forEach(updateCard);
  });

  bindOptions('[data-obd-mode]', button => {
    showcaseGrid.dataset.classicObd = button.dataset.obdMode;
    updateCard('classic');
  });

  // Native <dialog> lightbox with backdrop click close and focus restoration.
  const dialog = document.getElementById('lightbox-dialog');
  const dialogImg = document.getElementById('lightbox-img');
  const dialogTitle = document.getElementById('lightbox-title');
  const dialogClose = document.getElementById('lightbox-close');
  let lastTrigger = null;

  reducedMotion.addEventListener('change', () => {
    if (obdToggle.hidden || showcaseGrid.dataset.classicObd !== 'on') return;
    updateCard('classic');
    if (dialog?.open && lastTrigger?.id === 'sc-classic-btn') dialogImg.src = lastTrigger.dataset.lightboxSrc;
  });

  if (dialog && dialogImg && dialogTitle && dialogClose) {
    document.querySelectorAll('[data-lightbox-src]').forEach((trigger) => {
      trigger.addEventListener('click', () => {
        lastTrigger = trigger;
        dialogImg.src = trigger.dataset.lightboxSrc;
        dialogImg.alt = trigger.dataset.lightboxTitle || '';
        dialogTitle.textContent = trigger.dataset.lightboxTitle || 'Vista previa';
        dialog.showModal();
      });
    });

    dialogClose.addEventListener('click', () => dialog.close());
    dialog.addEventListener('click', (event) => {
      if (event.target === dialog) dialog.close();
    });
    dialog.addEventListener('close', () => {
      if (lastTrigger) {
        lastTrigger.focus();
        lastTrigger = null;
      }
    });
  }
})();
