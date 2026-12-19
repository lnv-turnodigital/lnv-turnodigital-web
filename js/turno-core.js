/* ==========================================================================
   LNV TurnoDigital — Núcleo Compartido y Sincronización Multi-Portal
   IESTP «Luis Negreiros Vega» · Proyecto Integrador 2026-II · Equipo 03
   ========================================================================== */

(function (global) {
  'use strict';

  const STORAGE_KEY = 'lnv_turnodigital_state_v1';
  const STUDENT_PREFS_KEY = 'lnv_turnodigital_student_v1';
  const SOUND_PREF_KEY = 'lnv_turnodigital_sound_v1';
  const STUDENT_SOUND_PREF_KEY = 'lnv_turnodigital_student_sound_v1';
  const SESSION_KEY = 'lnv_turnodigital_intranet_session_v1';
  const CHANNEL_NAME = 'lnv_turnodigital_sync_v1';

  const CAPACIDAD_MAXIMA = 100; // LinkedBlockingQueue<NumeroDeTurno>(100)

  const ESTADO_VENTANILLA = {
    DISPONIBLE: 'DISPONIBLE',
    LLAMANDO: 'LLAMANDO',
    ATENDIENDO: 'ATENDIENDO',
    PAUSA: 'PAUSA',
    DESHABILITADA: 'DESHABILITADA'
  };

  const PRIORIDAD_TURNO = {
    PREFERENCIAL: 'PREFERENCIAL',
    REGULAR: 'REGULAR'
  };

  const MOTIVOS_PREFERENCIALES = [
    'Adulto mayor (60+ años)',
    'Persona con discapacidad',
    'Mujer gestante',
    'Madre/padre con niño en brazos'
  ];

  // Escudo institucional SVG compartido (sin tonos morados)
  const LNV_CREST_SVG = `
    <svg viewBox="0 0 100 100" class="w-full h-full" xmlns="http://www.w3.org/2000/svg" role="img" aria-label="Escudo IESTP Luis Negreiros Vega">
      <g fill="#5E728E">
        <circle cx="50" cy="50" r="37.2" />
        <rect x="43" y="4" width="14" height="92" rx="2.4" />
        <rect x="43" y="4" width="14" height="92" rx="2.4" transform="rotate(30 50 50)" />
        <rect x="43" y="4" width="14" height="92" rx="2.4" transform="rotate(60 50 50)" />
        <rect x="43" y="4" width="14" height="92" rx="2.4" transform="rotate(90 50 50)" />
        <rect x="43" y="4" width="14" height="92" rx="2.4" transform="rotate(120 50 50)" />
        <rect x="43" y="4" width="14" height="92" rx="2.4" transform="rotate(150 50 50)" />
      </g>
      <g fill="#FFFFFF">
        <circle cx="50" cy="50" r="35" />
        <rect x="44.6" y="6.2" width="10.8" height="87.6" rx="2" />
        <rect x="44.6" y="6.2" width="10.8" height="87.6" rx="2" transform="rotate(30 50 50)" />
        <rect x="44.6" y="6.2" width="10.8" height="87.6" rx="2" transform="rotate(60 50 50)" />
        <rect x="44.6" y="6.2" width="10.8" height="87.6" rx="2" transform="rotate(90 50 50)" />
        <rect x="44.6" y="6.2" width="10.8" height="87.6" rx="2" transform="rotate(120 50 50)" />
        <rect x="44.6" y="6.2" width="10.8" height="87.6" rx="2" transform="rotate(150 50 50)" />
      </g>
      <g fill="#58B426">
        <circle cx="50" cy="50" r="33.2" />
        <rect x="45.7" y="7.8" width="8.6" height="84.4" rx="1.6" />
        <rect x="45.7" y="7.8" width="8.6" height="84.4" rx="1.6" transform="rotate(30 50 50)" />
        <rect x="45.7" y="7.8" width="8.6" height="84.4" rx="1.6" transform="rotate(60 50 50)" />
        <rect x="45.7" y="7.8" width="8.6" height="84.4" rx="1.6" transform="rotate(90 50 50)" />
        <rect x="45.7" y="7.8" width="8.6" height="84.4" rx="1.6" transform="rotate(120 50 50)" />
        <rect x="45.7" y="7.8" width="8.6" height="84.4" rx="1.6" transform="rotate(150 50 50)" />
      </g>
      <circle cx="50" cy="50" r="24.2" fill="#FFFFFF" />
      <circle cx="50" cy="50" r="22" fill="#FFFFFF" stroke="#5E728E" stroke-width="2.2" />
      <g fill="none" stroke="#526277" stroke-width="2">
        <ellipse cx="50" cy="50" rx="14.5" ry="5.8" />
        <ellipse cx="50" cy="50" rx="14.5" ry="5.8" transform="rotate(60 50 50)" />
        <ellipse cx="50" cy="50" rx="14.5" ry="5.8" transform="rotate(120 50 50)" />
      </g>
      <circle cx="50" cy="50" r="2" fill="#526277" />
    </svg>
  `;

  // Catálogo oficial de oficinas y trámites
  const OFFICES = [
    {
      id: 'SEC',
      name: 'Secretaría Académica',
      short: 'Secretaría',
      tramites: [
        'Constancia de estudios',
        'Certificado de notas',
        'Trámite de titulación',
        'Mesa de partes'
      ],
      iconSvg: `<svg class="w-5 h-5" fill="none" stroke="currentColor" stroke-width="1.8" viewBox="0 0 24 24"><path stroke-linecap="round" stroke-linejoin="round" d="M9 12h6m-6 4h6m2 5H7a2 2 0 01-2-2V5a2 2 0 012-2h5.586a1 1 0 01.707.293l5.414 5.414a1 1 0 01.293.707V19a2 2 0 01-2 2z"/></svg>`
    },
    {
      id: 'TES',
      name: 'Tesorería',
      short: 'Tesorería',
      tramites: [
        'Pago de matrícula',
        'Derecho de trámite',
        'Constancia de no adeudo'
      ],
      iconSvg: `<svg class="w-5 h-5" fill="none" stroke="currentColor" stroke-width="1.8" viewBox="0 0 24 24"><path stroke-linecap="round" stroke-linejoin="round" d="M3 10h18M7 15h1m4 0h1m-7 4h12a3 3 0 003-3V8a3 3 0 00-3-3H6a3 3 0 00-3 3v8a3 3 0 003 3z"/></svg>`
    },
    {
      id: 'REG',
      name: 'Registros Académicos',
      short: 'Registros',
      tramites: [
        'Matrícula extemporánea',
        'Convalidación de cursos',
        'Reserva de matrícula'
      ],
      iconSvg: `<svg class="w-5 h-5" fill="none" stroke="currentColor" stroke-width="1.8" viewBox="0 0 24 24"><path stroke-linecap="round" stroke-linejoin="round" d="M12 6.253v13m0-13C10.832 5.477 9.246 5 7.5 5S4.168 5.477 3 6.253v13C4.168 18.477 5.754 18 7.5 18s3.332.477 4.5 1.253m0-13C13.168 5.477 14.754 5 16.5 5c1.747 0 3.332.477 4.5 1.253v13C19.832 18.477 18.247 18 16.5 18c-1.746 0-3.332.477-4.5 1.253"/></svg>`
    },
    {
      id: 'BIE',
      name: 'Bienestar Estudiantil',
      short: 'Bienestar',
      tramites: [
        'Beca socioeconómica',
        'Seguro estudiantil',
        'Orientación estudiantil'
      ],
      iconSvg: `<svg class="w-5 h-5" fill="none" stroke="currentColor" stroke-width="1.8" viewBox="0 0 24 24"><path stroke-linecap="round" stroke-linejoin="round" d="M9 12l2 2 4-4m5.618-4.016A11.955 11.955 0 0112 2.944a11.955 11.955 0 01-8.618 3.04A12.02 12.02 0 003 9c0 5.591 3.824 10.29 9 11.622 5.176-1.332 9-6.03 9-11.622 0-1.042-.133-2.052-.382-3.016z"/></svg>`
    }
  ];

  // Cuentas de acceso para la Consola Privada (Intranet)
  const INTRANET_USERS = [
    {
      username: 'ventanilla1',
      pin: '1001',
      role: 'operator',
      windowId: 1,
      displayName: 'Sra. Marisol Quispe',
      roleLabel: 'Personal · Ventanilla 01'
    },
    {
      username: 'ventanilla2',
      pin: '1002',
      role: 'operator',
      windowId: 2,
      displayName: 'Sr. Ricardo Huamán',
      roleLabel: 'Personal · Ventanilla 02'
    },
    {
      username: 'ventanilla3',
      pin: '1003',
      role: 'operator',
      windowId: 3,
      displayName: 'Srta. Carla Salazar',
      roleLabel: 'Personal · Ventanilla 03'
    },
    {
      username: 'supervisor',
      pin: '2026',
      role: 'supervisor',
      windowId: null,
      displayName: 'Supervisor Operativo',
      roleLabel: 'Supervisor · Acceso Total'
    }
  ];

  const PRIMARY_AREAS_BY_WINDOW = {
    1: ['SEC', 'BIE'],
    2: ['TES'],
    3: ['REG']
  };

  function getPrimaryAreasForWindow(windowId) {
    return PRIMARY_AREAS_BY_WINDOW[windowId] || [];
  }

  // =========================================================================
  // UTILIDADES DE FECHA, HORA Y FORMATO
  // =========================================================================
  function toMs(val) {
    if (!val) return 0;
    if (typeof val === 'number') return val;
    if (val instanceof Date) return val.getTime();
    const parsed = Date.parse(val);
    return Number.isNaN(parsed) ? 0 : parsed;
  }

  function formatDateCompact(dateInput) {
    const d = dateInput instanceof Date ? dateInput : new Date(toMs(dateInput) || Date.now());
    const y = d.getFullYear();
    const m = String(d.getMonth() + 1).padStart(2, '0');
    const day = String(d.getDate()).padStart(2, '0');
    return `${y}${m}${day}`;
  }

  function formatTime(dateInput, withMs = false) {
    const d = dateInput instanceof Date ? dateInput : new Date(toMs(dateInput) || Date.now());
    const hh = String(d.getHours()).padStart(2, '0');
    const mm = String(d.getMinutes()).padStart(2, '0');
    const ss = String(d.getSeconds()).padStart(2, '0');
    if (!withMs) return `${hh}:${mm}:${ss}`;
    const ms = String(d.getMilliseconds()).padStart(3, '0');
    return `${hh}:${mm}:${ss}.${ms}`;
  }

  function formatDuration(ms) {
    const totalSec = Math.max(0, Math.floor(ms / 1000));
    const mins = Math.floor(totalSec / 60);
    const secs = totalSec % 60;
    return `${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
  }

  function escapeHtml(str) {
    return String(str ?? '')
      .replace(/&/g, '&amp;')
      .replace(/</g, '&lt;')
      .replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;')
      .replace(/'/g, '&#39;');
  }

  function getOfficeById(id) {
    return OFFICES.find(o => o.id === id) || OFFICES[0];
  }

  // =========================================================================
  // ESTADO CENTRAL PERSISTENTE Y SINCRONIZADO
  // =========================================================================
  function createDefaultState() {
    return {
      version: 1,
      chimeSeq: 0,
      emisionPausada: false,
      autoWorkersActive: false,

      atomicCorrelativo: 0,
      queueSeqCounter: 0,
      totalEmitidosSesion: 0,
      totalRechazados503: 0,
      totalRechazados409: 0,
      preferencialesSeguidos: 0,
      adelantosAntiInanicion: 0,
      qrValidatedCodes: {},
      issuedFullCodes: [],
      queueCodes: [],
      ticketsByCode: {},
      completedCodes: [],
      cancelledCodes: [],

      windows: [
        {
          id: 1,
          name: 'Ventanilla 01',
          areaLabel: 'Secretaría y Bienestar · Apoyo General',
          primaryOffices: ['SEC', 'BIE'],
          operator: 'Sra. Marisol Quispe',
          enabled: true,
          status: ESTADO_VENTANILLA.DISPONIBLE,
          currentTicketCode: null,
          serviceStartTime: null,
          history: []
        },
        {
          id: 2,
          name: 'Ventanilla 02',
          areaLabel: 'Tesorería · Apoyo General',
          primaryOffices: ['TES'],
          operator: 'Sr. Ricardo Huamán',
          enabled: true,
          status: ESTADO_VENTANILLA.DISPONIBLE,
          currentTicketCode: null,
          serviceStartTime: null,
          history: []
        },
        {
          id: 3,
          name: 'Ventanilla 03',
          areaLabel: 'Registros · Apoyo General',
          primaryOffices: ['REG'],
          operator: 'Srta. Carla Salazar',
          enabled: true,
          status: ESTADO_VENTANILLA.DISPONIBLE,
          currentTicketCode: null,
          serviceStartTime: null,
          history: []
        }
      ],

      lastCalled: null,
      auditLog: []
    };
  }

  let sharedState = null;
  let lastSeenVersion = 0;
  let lastSeenChimeSeq = 0;
  let syncChannel = null;
  const syncListeners = [];
  let pendingModalConfirm = null;

  try {
    if (typeof BroadcastChannel !== 'undefined') {
      syncChannel = new BroadcastChannel(CHANNEL_NAME);
    }
  } catch (err) {
    syncChannel = null;
  }

  function normalizeLoadedState(parsed) {
    if (!parsed || typeof parsed !== 'object' || !Array.isArray(parsed.windows)) {
      return null;
    }
    parsed.queueSeqCounter = parsed.queueSeqCounter || parsed.atomicCorrelativo || 0;
    parsed.totalRechazados409 = parsed.totalRechazados409 || 0;
    parsed.totalRechazados429 = parsed.totalRechazados429 || 0;
    parsed.deviceActiveCode = parsed.deviceActiveCode || null;
    parsed.preferencialesSeguidos = parsed.preferencialesSeguidos || 0;
    parsed.adelantosAntiInanicion = parsed.adelantosAntiInanicion || 0;
    parsed.qrValidatedCodes = parsed.qrValidatedCodes || {};
    parsed.ticketsByCode = parsed.ticketsByCode || {};
    const areaLabelsById = {
      1: 'Secretaría y Bienestar · Apoyo General',
      2: 'Tesorería · Apoyo General',
      3: 'Registros · Apoyo General'
    };
    parsed.windows.forEach(w => {
      w.primaryOffices = getPrimaryAreasForWindow(w.id);
      if (areaLabelsById[w.id]) w.areaLabel = areaLabelsById[w.id];
    });
    Object.values(parsed.ticketsByCode).forEach(t => {
      if (!t.priority) t.priority = PRIORIDAD_TURNO.REGULAR;
      if (t.priorityReason === undefined) t.priorityReason = '';
      if (!t.priorityStatus) {
        t.priorityStatus = t.priority === PRIORIDAD_TURNO.PREFERENCIAL ? 'PENDIENTE_VALIDACION' : 'NO_APLICA';
      }
      if (!t.queueSeq) t.queueSeq = t.correlativo || 0;
    });
    return parsed;
  }

  function readStateFromStorage() {
    try {
      const raw = localStorage.getItem(STORAGE_KEY);
      if (!raw) return null;
      return normalizeLoadedState(JSON.parse(raw));
    } catch (err) {
      return null;
    }
  }

  function writeStateToStorage(stateObj) {
    try {
      localStorage.setItem(STORAGE_KEY, JSON.stringify(stateObj));
    } catch (err) {
      // Ignorar si el almacenamiento está restringido
    }
  }

  function saveState(options = {}) {
    sharedState.version = (sharedState.version || 0) + 1;
    if (options.chime) {
      sharedState.chimeSeq = (sharedState.chimeSeq || 0) + 1;
      lastSeenChimeSeq = sharedState.chimeSeq;
    }
    lastSeenVersion = sharedState.version;
    writeStateToStorage(sharedState);

    if (syncChannel) {
      try {
        syncChannel.postMessage({
          type: 'STATE_SYNC',
          version: sharedState.version,
          chimeSeq: sharedState.chimeSeq,
          flash: !!options.flash
        });
      } catch (err) {
        // Ignorar errores de canal
      }
    }
    notifyListeners({ isRemote: false, chime: false, flash: !!options.flash });
  }

  function loadOrBootstrapState() {
    const existing = readStateFromStorage();
    if (existing) {
      sharedState = existing;
      lastSeenVersion = existing.version || 0;
      lastSeenChimeSeq = existing.chimeSeq || 0;
      return sharedState;
    }

    sharedState = createDefaultState();

    // Precarga inicial realista (sin activar timbre), incluyendo 1 turno preferencial en cola
    const now = Date.now();
    const t1 = emitTicketInternal('SEC', 'Constancia de estudios', '72941058', 'Inicialización', PRIORIDAD_TURNO.REGULAR, '');
    if (t1.ok) {
      callNextInternal(1, true);
      startAttentionInternal(1);
      sharedState.windows[0].serviceStartTime = now - 105000;
    }

    const t2 = emitTicketInternal('TES', 'Pago de matrícula', '74819203', 'Inicialización', PRIORIDAD_TURNO.REGULAR, '');
    const t3 = emitTicketInternal('REG', 'Convalidación de cursos', '71583920', 'Inicialización', PRIORIDAD_TURNO.REGULAR, '');
    const t4 = emitTicketInternal('BIE', 'Beca socioeconómica', '40918273', 'Inicialización', PRIORIDAD_TURNO.PREFERENCIAL, MOTIVOS_PREFERENCIALES[0]);

    if (t2.ok) {
      t2.ticket.createdAt = now - 240000;
      saveStudentPrefs({ activeStudentCode: t2.ticket.code, recentCodes: [t2.ticket.code] });
    }
    if (t3.ok) t3.ticket.createdAt = now - 155000;
    if (t4.ok) t4.ticket.createdAt = now - 75000;

    sharedState.chimeSeq = 0;
    lastSeenChimeSeq = 0;
    sharedState.version = 1;
    lastSeenVersion = 1;
    writeStateToStorage(sharedState);
    return sharedState;
  }

  function getState() {
    if (!sharedState) loadOrBootstrapState();
    return sharedState;
  }

  function getTicket(code) {
    if (!code) return null;
    return getState().ticketsByCode[code] || null;
  }

  function getQueueTickets() {
    const st = getState();
    return st.queueCodes.map(c => st.ticketsByCode[c]).filter(Boolean);
  }

  function getWindowCurrentTicket(win) {
    return win && win.currentTicketCode ? getTicket(win.currentTicketCode) : null;
  }

  function addAuditLogInternal(component, detail) {
    sharedState.auditLog.unshift({
      time: formatTime(Date.now(), true),
      component,
      detail
    });
    if (sharedState.auditLog.length > 140) {
      sharedState.auditLog.pop();
    }
  }

  // =========================================================================
  // PREFERENCIAS LOCALES (ESTUDIANTE, SONIDO, SESIÓN INTRANET)
  // =========================================================================
  function getStudentPrefs() {
    try {
      const raw = localStorage.getItem(STUDENT_PREFS_KEY);
      if (raw) {
        const parsed = JSON.parse(raw);
        return {
          activeStudentCode: parsed.activeStudentCode || null,
          recentCodes: Array.isArray(parsed.recentCodes) ? parsed.recentCodes : []
        };
      }
    } catch (err) {
      // Ignorar
    }
    return { activeStudentCode: null, recentCodes: [] };
  }

  function saveStudentPrefs(prefs) {
    try {
      localStorage.setItem(STUDENT_PREFS_KEY, JSON.stringify(prefs));
    } catch (err) {
      // Ignorar
    }
  }

  function isSoundEnabled() {
    try {
      const val = localStorage.getItem(SOUND_PREF_KEY);
      return val === null ? true : val === 'true';
    } catch (err) {
      return true;
    }
  }

  function setSoundEnabled(enabled) {
    try {
      localStorage.setItem(SOUND_PREF_KEY, enabled ? 'true' : 'false');
    } catch (err) {
      // Ignorar
    }
  }

  function isStudentSoundEnabled() {
    try {
      const val = localStorage.getItem(STUDENT_SOUND_PREF_KEY);
      return val === null ? true : val === 'true';
    } catch (err) {
      return true;
    }
  }

  function setStudentSoundEnabled(enabled) {
    try {
      localStorage.setItem(STUDENT_SOUND_PREF_KEY, enabled ? 'true' : 'false');
    } catch (err) {
      // Ignorar
    }
  }

  function getIntranetSession() {
    try {
      const raw = sessionStorage.getItem(SESSION_KEY);
      return raw ? JSON.parse(raw) : null;
    } catch (err) {
      return null;
    }
  }

  function loginIntranet(username, pin) {
    const cleanUser = String(username || '').trim().toLowerCase();
    const cleanPin = String(pin || '').trim();
    const account = INTRANET_USERS.find(u => u.username === cleanUser && u.pin === cleanPin);
    if (!account) return null;

    const session = {
      username: account.username,
      role: account.role,
      windowId: account.windowId,
      displayName: account.displayName,
      roleLabel: account.roleLabel,
      loggedAt: Date.now()
    };
    try {
      sessionStorage.setItem(SESSION_KEY, JSON.stringify(session));
    } catch (err) {
      // Ignorar
    }
    return session;
  }

  function logoutIntranet() {
    try {
      sessionStorage.removeItem(SESSION_KEY);
    } catch (err) {
      // Ignorar
    }
  }

  // =========================================================================
  // SINCRONIZACIÓN MULTI-PESTAÑA (BroadcastChannel + storage + respaldo)
  // =========================================================================
  function notifyListeners(meta) {
    syncListeners.forEach(fn => {
      try {
        fn(getState(), meta);
      } catch (err) {
        // No detener otros listeners
      }
    });
  }

  function handleRemoteRefresh(forceFlash = false) {
    if (javaBackendActive) return;
    const latest = readStateFromStorage();
    if (!latest) return;
    if ((latest.version || 0) === lastSeenVersion) return;

    const remoteChime = (latest.chimeSeq || 0) > lastSeenChimeSeq;
    sharedState = latest;
    lastSeenVersion = latest.version || 0;
    lastSeenChimeSeq = latest.chimeSeq || 0;

    notifyListeners({
      isRemote: true,
      chime: remoteChime,
      flash: forceFlash || remoteChime
    });
  }

  function subscribeSync(callback) {
    syncListeners.push(callback);
  }

  if (syncChannel) {
    syncChannel.onmessage = (event) => {
      if (javaBackendActive) return;
      const data = event.data || {};
      handleRemoteRefresh(!!data.flash);
    };
  }

  global.addEventListener('storage', (event) => {
    if (javaBackendActive) return;
    if (event.key === STORAGE_KEY) {
      handleRemoteRefresh(false);
    }
  });

  // Respaldo ligero cada 700 ms (solo en modo local sin backend Java)
  const localSyncTimer = setInterval(() => {
    handleRemoteRefresh(false);
  }, 700);

  // =========================================================================
  // TIMBRE INSTITUCIONAL (WEB AUDIO API)
  // =========================================================================
  let audioCtx = null;
  function unlockAudio() {
    try {
      if (!audioCtx) {
        const AudioContextClass = global.AudioContext || global.webkitAudioContext;
        if (!AudioContextClass) return;
        audioCtx = new AudioContextClass();
      }
      if (audioCtx.state === 'suspended') {
        audioCtx.resume();
      }
    } catch (err) {
      // Ignorar
    }
  }

  function playInstitutionalChime() {
    if (!isSoundEnabled()) return;
    try {
      unlockAudio();
      if (!audioCtx) return;
      const now = audioCtx.currentTime;
      const notes = [659.25, 523.25];
      notes.forEach((freq, idx) => {
        const osc = audioCtx.createOscillator();
        const gain = audioCtx.createGain();
        osc.type = 'sine';
        osc.frequency.setValueAtTime(freq, now + idx * 0.22);
        gain.gain.setValueAtTime(0.001, now + idx * 0.22);
        gain.gain.exponentialRampToValueAtTime(0.13, now + idx * 0.22 + 0.03);
        gain.gain.exponentialRampToValueAtTime(0.001, now + idx * 0.22 + 0.36);
        osc.connect(gain);
        gain.connect(audioCtx.destination);
        osc.start(now + idx * 0.22);
        osc.stop(now + idx * 0.22 + 0.38);
      });
    } catch (err) {
      // Ignorar restricción de reproducción automática
    }
  }

  // Alerta sonora nítida para celular del estudiante (llamado / re-llamado)
  function playStudentAlertChime(isRecall = false) {
    if (!isStudentSoundEnabled()) return;
    try {
      unlockAudio();
      if (!audioCtx) return;
      const now = audioCtx.currentTime;
      const notes = isRecall
        ? [783.99, 987.77, 783.99, 1046.5] // Re-llamado: más enfático
        : [587.33, 783.99, 987.77];        // Primer llamado: claro y amigable
      notes.forEach((freq, idx) => {
        const osc = audioCtx.createOscillator();
        const gain = audioCtx.createGain();
        osc.type = 'triangle';
        const t0 = now + idx * 0.16;
        osc.frequency.setValueAtTime(freq, t0);
        gain.gain.setValueAtTime(0.001, t0);
        gain.gain.exponentialRampToValueAtTime(0.18, t0 + 0.025);
        gain.gain.exponentialRampToValueAtTime(0.001, t0 + 0.32);
        osc.connect(gain);
        gain.connect(audioCtx.destination);
        osc.start(t0);
        osc.stop(t0 + 0.34);
      });
    } catch (err) {
      // Ignorar restricción de reproducción automática
    }
  }

  // =========================================================================
  // NÚCLEO CONCURRENTE (ESPEJO DE ARQUITECTURA JAVA 21 - PriorityBlockingQueue)
  // =========================================================================
  function comparePriorityTickets(codeA, codeB) {
    const st = getState();
    const a = st.ticketsByCode[codeA];
    const b = st.ticketsByCode[codeB];
    if (!a && !b) return 0;
    if (!a) return 1;
    if (!b) return -1;
    const rankA = a.priority === PRIORIDAD_TURNO.PREFERENCIAL ? 0 : 1;
    const rankB = b.priority === PRIORIDAD_TURNO.PREFERENCIAL ? 0 : 1;
    if (rankA !== rankB) return rankA - rankB;
    return (a.queueSeq || a.correlativo) - (b.queueSeq || b.correlativo);
  }

  function insertIntoPriorityQueue(ticket) {
    const st = getState();
    if (!st.queueCodes.includes(ticket.code)) {
      st.queueCodes.push(ticket.code);
    }
    st.queueCodes.sort(comparePriorityTickets);
    return st.queueCodes.indexOf(ticket.code) + 1;
  }

  function findActiveTicketByDni(dni) {
    const cleanDni = String(dni || '').replace(/[^0-9A-Za-z]/g, '').trim().toUpperCase();
    if (!cleanDni) return null;
    const st = getState();
    return Object.values(st.ticketsByCode).find(t =>
      t &&
      String(t.dni || '').trim().toUpperCase() === cleanDni &&
      (t.status === 'EN_COLA' || t.status === 'LLAMANDO' || t.status === 'ATENDIENDO')
    ) || null;
  }

  function emitTicketInternal(
    officeId,
    tramite,
    dni = '',
    source = 'PortalEstudiante',
    priority = PRIORIDAD_TURNO.REGULAR,
    priorityReason = ''
  ) {
    const st = getState();

    if (st.emisionPausada) {
      st.totalRechazados503++;
      addAuditLogInternal('GestorColas', `HTTP 503 rechazado (${source}): emisión pausada por Supervisor. Correlativo intacto (${String(st.atomicCorrelativo).padStart(3, '0')}).`);
      return {
        ok: false,
        status: 503,
        reason: 'La emisión de turnos está pausada temporalmente por el área administrativa.'
      };
    }

    if (st.queueCodes.length >= CAPACIDAD_MAXIMA) {
      st.totalRechazados503++;
      addAuditLogInternal('GestorColas', `HTTP 503 Service Unavailable (${source}): cola llena (100/100). Correlativo intacto (${String(st.atomicCorrelativo).padStart(3, '0')}).`);
      return {
        ok: false,
        status: 503,
        reason: 'La sala de espera alcanzó el límite de 100 turnos. Intenta nuevamente en unos minutos.'
      };
    }

    const cleanDni = String(dni || '').replace(/[^0-9A-Za-z]/g, '').trim().toUpperCase();
    if (cleanDni) {
      const existingActive = findActiveTicketByDni(cleanDni);
      if (existingActive) {
        st.totalRechazados409 = (st.totalRechazados409 || 0) + 1;
        const statusText = existingActive.status === 'EN_COLA'
          ? 'en espera'
          : existingActive.status === 'LLAMANDO'
            ? `siendo llamado en Ventanilla 0${existingActive.assignedWindowId}`
            : `en atención en Ventanilla 0${existingActive.assignedWindowId}`;
        addAuditLogInternal(
          'GestorColas',
          `HTTP 409 Conflict (${source}): DNI/código ${cleanDni} ya posee turno activo ${existingActive.code} (${existingActive.status}). Correlativo intacto (${String(st.atomicCorrelativo).padStart(3, '0')}).`
        );
        return {
          ok: false,
          status: 409,
          existingTicket: existingActive,
          reason: `El DNI/código ${cleanDni} ya tiene el turno activo ${existingActive.code} (${statusText}). Espera a que termine o cancélalo para pedir otro.`
        };
      }
    }

    const isPreferencial = priority === PRIORIDAD_TURNO.PREFERENCIAL;
    const cleanReason = isPreferencial ? (String(priorityReason || '').trim() || MOTIVOS_PREFERENCIALES[0]) : '';

    const correlativo = ++st.atomicCorrelativo;
    const queueSeq = ++st.queueSeqCounter;
    const office = getOfficeById(officeId);
    const now = Date.now();
    const shortCode = `${office.id}-${String(correlativo).padStart(3, '0')}`;
    const fullCode = `${office.id}-${formatDateCompact(now)}-${String(correlativo).padStart(3, '0')}`;

    const ticket = {
      correlativo,
      queueSeq,
      code: shortCode,
      fullCode,
      officeId: office.id,
      officeName: office.name,
      tramite,
      dni: cleanDni,
      priority: isPreferencial ? PRIORIDAD_TURNO.PREFERENCIAL : PRIORIDAD_TURNO.REGULAR,
      priorityReason: cleanReason,
      priorityStatus: isPreferencial ? 'PENDIENTE_VALIDACION' : 'NO_APLICA',
      createdAt: now,
      status: 'EN_COLA',
      assignedWindowId: null,
      calledAt: null,
      finishedAt: null,
      derivedNote: ''
    };

    st.ticketsByCode[ticket.code] = ticket;
    st.issuedFullCodes.push(ticket.fullCode);
    st.totalEmitidosSesion++;
    const position = insertIntoPriorityQueue(ticket);

    addAuditLogInternal(
      'GeneradorTickets',
      `HTTP 201 · Emitido ${ticket.fullCode} [${ticket.priority}${cleanReason ? ': ' + cleanReason : ''}] (${office.short} - ${tramite}) · Posición PriorityBlockingQueue: #${position}.`
    );
    return { ok: true, status: 201, ticket, position };
  }

  function emitTicketCore(
    officeId,
    tramite,
    dni = '',
    source = 'PortalEstudiante',
    priority = PRIORIDAD_TURNO.REGULAR,
    priorityReason = ''
  ) {
    const res = emitTicketInternal(officeId, tramite, dni, source, priority, priorityReason);
    saveState();
    return res;
  }

  function cancelTicketInternal(code, actor = 'Estudiante') {
    const st = getState();
    const ticket = st.ticketsByCode[code];
    if (!ticket) return { ok: false, reason: 'No encontramos ese código de turno.' };

    if (ticket.status !== 'EN_COLA') {
      addAuditLogInternal('GestorColas', `replace(${code}, EN_COLA, CANCELADO) RECHAZADO (${actor}): el turno ya pasó a estado ${ticket.status}.`);
      return {
        ok: false,
        reason: `Este turno ya no se puede cancelar porque actualmente está ${ticket.status === 'LLAMANDO' ? 'siendo llamado' : 'en atención o cerrado'}.`
      };
    }

    const idx = st.queueCodes.indexOf(code);
    if (idx !== -1) st.queueCodes.splice(idx, 1);

    ticket.status = 'CANCELADO';
    ticket.finishedAt = Date.now();
    st.cancelledCodes.push(code);

    addAuditLogInternal('GestorColas', `replace(${code}, EN_COLA, CANCELADO) EXITOSO (${actor}). Retirado de cola compartida y excluido de TV.`);
    return { ok: true, ticket };
  }

  function cancelTicketCore(code, actor = 'Estudiante') {
    const res = cancelTicketInternal(code, actor);
    saveState();
    return res;
  }

  function callNextInternal(windowId, silent = false) {
    const st = getState();
    const win = st.windows.find(w => w.id === windowId);
    if (!win) return { ok: false };

    if (!win.enabled || win.status === ESTADO_VENTANILLA.DESHABILITADA) {
      if (!silent) showToast('Ventanilla deshabilitada', `${win.name} fue deshabilitada por el Supervisor.`, 'warning');
      return { ok: false };
    }
    if (win.status === ESTADO_VENTANILLA.PAUSA) {
      if (!silent) showToast('Ventanilla en pausa', 'Reanuda tu ventanilla antes de llamar al siguiente estudiante.', 'warning');
      return { ok: false };
    }
    if (win.currentTicketCode) {
      if (!silent) showToast('Atención en curso', `Finaliza el turno ${win.currentTicketCode} antes de llamar otro.`, 'warning');
      return { ok: false };
    }

    // Limpiar códigos inválidos al frente si existieran
    st.queueCodes = st.queueCodes.filter(c => {
      const cand = st.ticketsByCode[c];
      return cand && cand.status === 'EN_COLA';
    });

    let nextTicket = null;
    let routingMode = 'Afinidad de área';
    if (st.queueCodes.length > 0) {
      const primaryAreas = getPrimaryAreasForWindow(win.id);
      const pickWithAffinity = (preferential) => {
        const matchTier = (c) => {
          const tk = st.ticketsByCode[c];
          if (!tk) return false;
          return preferential
            ? tk.priority === PRIORIDAD_TURNO.PREFERENCIAL
            : tk.priority !== PRIORIDAD_TURNO.PREFERENCIAL;
        };
        const affinityIdx = st.queueCodes.findIndex(c => matchTier(c) && primaryAreas.includes(st.ticketsByCode[c]?.officeId));
        if (affinityIdx !== -1) return { idx: affinityIdx, mode: 'Afinidad de área' };
        const fallbackIdx = st.queueCodes.findIndex(matchTier);
        if (fallbackIdx !== -1) return { idx: fallbackIdx, mode: 'Apoyo polivalente' };
        return null;
      };

      const prefChoice = pickWithAffinity(true);
      const regChoice = pickWithAffinity(false);

      let selection = null;
      if (prefChoice && (!regChoice || (st.preferencialesSeguidos || 0) < 3)) {
        selection = prefChoice;
        st.preferencialesSeguidos = (st.preferencialesSeguidos || 0) + 1;
      } else if (regChoice) {
        if (prefChoice && (st.preferencialesSeguidos || 0) >= 3) {
          st.adelantosAntiInanicion = (st.adelantosAntiInanicion || 0) + 1;
          addAuditLogInternal(
            'GestorColas',
            `Política anti-inanición (3:1): turno REGULAR ${st.queueCodes[regChoice.idx]} avanza tras 3 preferenciales consecutivos.`
          );
        }
        selection = regChoice;
        st.preferencialesSeguidos = 0;
      } else {
        selection = { idx: 0, mode: 'Apoyo polivalente' };
      }

      routingMode = selection.mode;
      const [chosenCode] = st.queueCodes.splice(selection.idx, 1);
      nextTicket = st.ticketsByCode[chosenCode] || null;
    }

    if (!nextTicket) {
      if (!silent) showToast('Sin estudiantes en espera', 'No hay turnos pendientes por ahora. La ventanilla queda lista.', 'info');
      return { ok: false };
    }

    const now = Date.now();
    nextTicket.status = 'LLAMANDO';
    nextTicket.assignedWindowId = win.id;
    nextTicket.calledAt = now;

    win.currentTicketCode = nextTicket.code;
    win.status = ESTADO_VENTANILLA.LLAMANDO;
    win.serviceStartTime = now;

    st.lastCalled = {
      ticketCode: nextTicket.code,
      fullCode: nextTicket.fullCode,
      officeName: nextTicket.officeName,
      tramite: nextTicket.tramite,
      priority: nextTicket.priority,
      priorityReason: nextTicket.priorityReason,
      windowId: win.id,
      windowName: win.name,
      calledAt: now,
      isRecall: false
    };

    addAuditLogInternal(
      'VentanillaWorker',
      `${win.name} ejecutó take() de PriorityBlockingQueue -> replace(${nextTicket.code}, EN_COLA, LLAMADO) [${nextTicket.priority} · ${routingMode}] asignado exclusivamente.`
    );
    addAuditLogInternal('ServicioNotificacion', `SSE broadcast -> ${nextTicket.code} (${nextTicket.priority}) llamado en ${win.name} (CopyOnWriteArrayList · < 150 ms).`);

    return { ok: true, ticket: nextTicket };
  }

  function callNextInWindow(windowId, silent = false) {
    const res = callNextInternal(windowId, silent);
    if (res.ok) {
      saveState({ chime: true, flash: true });
    }
    return res.ok;
  }

  function recallCurrentInWindow(windowId) {
    const st = getState();
    const win = st.windows.find(w => w.id === windowId);
    const t = getWindowCurrentTicket(win);
    if (!win || !t || win.status !== ESTADO_VENTANILLA.LLAMANDO) return;

    st.lastCalled = {
      ticketCode: t.code,
      fullCode: t.fullCode,
      officeName: t.officeName,
      tramite: t.tramite,
      priority: t.priority,
      priorityReason: t.priorityReason,
      windowId: win.id,
      windowName: win.name,
      calledAt: Date.now(),
      isRecall: true
    };

    addAuditLogInternal('ServicioNotificacion', `Re-llamado SSE -> ${t.code} repetido en ${win.name} con aviso sonoro y destello en TV.`);
    showToast('Llamado repetido', `Se volvió a anunciar el turno ${t.code} en la pantalla del hall principal.`, 'info');
    saveState({ chime: true, flash: true });
  }

  function startAttentionInternal(windowId) {
    const st = getState();
    const win = st.windows.find(w => w.id === windowId);
    const t = getWindowCurrentTicket(win);
    if (!win || !t || win.status !== ESTADO_VENTANILLA.LLAMANDO) return false;

    win.status = ESTADO_VENTANILLA.ATENDIENDO;
    t.status = 'ATENDIENDO';
    win.serviceStartTime = Date.now();

    if (t.priority === PRIORIDAD_TURNO.PREFERENCIAL) {
      t.priorityStatus = 'VALIDADO';
      addAuditLogInternal('VentanillaWorker', `${win.name} VALIDÓ atención preferencial (${t.priorityReason || 'Acreditado'}) y pasó a ATENDIENDO para ${t.code}.`);
    } else {
      addAuditLogInternal('VentanillaWorker', `${win.name} actualizó ConcurrentHashMap a ATENDIENDO para ${t.code}.`);
    }
    return true;
  }

  function startAttentionInWindow(windowId) {
    if (startAttentionInternal(windowId)) {
      saveState();
    }
  }

  function finishAttentionInternal(windowId, derivedNote = '') {
    const st = getState();
    const win = st.windows.find(w => w.id === windowId);
    const finished = getWindowCurrentTicket(win);
    if (!win || !finished || win.status !== ESTADO_VENTANILLA.ATENDIENDO) return null;

    const now = Date.now();
    finished.status = 'FINALIZADO';
    finished.finishedAt = now;
    finished.derivedNote = derivedNote;
    const durationMs = now - (toMs(win.serviceStartTime) || toMs(finished.calledAt) || toMs(finished.createdAt));

    st.completedCodes.unshift(finished.code);
    win.history.unshift({
      code: finished.code,
      officeName: finished.officeName,
      tramite: finished.tramite,
      priority: finished.priority,
      finishedAt: formatTime(now),
      duration: formatDuration(durationMs),
      derivedNote
    });
    if (win.history.length > 10) win.history.pop();

    win.currentTicketCode = null;
    win.serviceStartTime = null;
    win.status = win.enabled ? ESTADO_VENTANILLA.DISPONIBLE : ESTADO_VENTANILLA.DESHABILITADA;

    addAuditLogInternal('VentanillaWorker', `${win.name} finalizó ${finished.code}${derivedNote ? ' (' + derivedNote + ')' : ''} -> retorna a DISPONIBLE.`);
    return finished;
  }

  function finishAttentionInWindow(windowId, derivedNote = '') {
    const finished = finishAttentionInternal(windowId, derivedNote);
    if (finished) saveState();
    return finished;
  }

  /**
   * Cancela un turno activo o en llamado desde la Ventanilla (ej. estudiante no se presentó)
   */
  function cancelWindowTicket(windowId, reason = 'Cancelado en ventanilla') {
    const st = getState();
    const win = st.windows.find(w => w.id === windowId);
    const ticket = getWindowCurrentTicket(win);
    if (!win || !ticket) {
      return { ok: false, reason: 'No hay un turno activo en esta ventanilla.' };
    }
    if (win.status !== ESTADO_VENTANILLA.LLAMANDO && win.status !== ESTADO_VENTANILLA.ATENDIENDO) {
      return { ok: false, reason: 'El turno no se encuentra en un estado cancelable.' };
    }

    ticket.status = 'CANCELADO';
    ticket.finishedAt = Date.now();
    ticket.derivedNote = reason;
    st.cancelledCodes.push(ticket.code);

    if (st.lastCalled && st.lastCalled.ticketCode === ticket.code) {
      st.lastCalled = null;
    }

    win.currentTicketCode = null;
    win.serviceStartTime = null;
    win.status = win.enabled ? ESTADO_VENTANILLA.DISPONIBLE : ESTADO_VENTANILLA.DESHABILITADA;

    addAuditLogInternal(
      'VentanillaWorker',
      `${win.name} canceló el turno ${ticket.code} (${reason}) -> retorna a DISPONIBLE.`
    );
    saveState();
    return { ok: true, ticket };
  }

  /**
   * Reclasifica un turno Preferencial no acreditado a turno Regular y lo reinserta en la cola regular
   */
  function reclassifyToRegularInWindow(windowId, reason = 'No acredita condición preferencial') {
    const st = getState();
    const win = st.windows.find(w => w.id === windowId);
    const ticket = getWindowCurrentTicket(win);
    if (!win || !ticket) {
      return { ok: false, reason: 'No hay un turno activo en esta ventanilla.' };
    }
    if (ticket.priority !== PRIORIDAD_TURNO.PREFERENCIAL) {
      return { ok: false, reason: 'Este turno ya es de tipo Regular.' };
    }
    if (win.status !== ESTADO_VENTANILLA.LLAMANDO && win.status !== ESTADO_VENTANILLA.ATENDIENDO) {
      return { ok: false, reason: 'El turno no está en un estado válido para reclasificar.' };
    }

    ticket.priority = PRIORIDAD_TURNO.REGULAR;
    ticket.priorityReason = '';
    ticket.priorityStatus = 'RECLASIFICADO_A_REGULAR';
    ticket.status = 'EN_COLA';
    ticket.assignedWindowId = null;
    ticket.calledAt = null;
    ticket.queueSeq = ++st.queueSeqCounter;

    if (st.lastCalled && st.lastCalled.ticketCode === ticket.code) {
      st.lastCalled = null;
    }

    win.currentTicketCode = null;
    win.serviceStartTime = null;
    win.status = win.enabled ? ESTADO_VENTANILLA.DISPONIBLE : ESTADO_VENTANILLA.DESHABILITADA;

    const newPosition = insertIntoPriorityQueue(ticket);
    addAuditLogInternal(
      'GestorColas',
      `${win.name} reclasificó ${ticket.code} de PREFERENCIAL a REGULAR (${reason}) -> reinsertado en PriorityBlockingQueue puesto #${newPosition}.`
    );
    saveState();
    return { ok: true, ticket, position: newPosition };
  }

  function togglePauseWindow(windowId) {
    const st = getState();
    const win = st.windows.find(w => w.id === windowId);
    if (!win) return;

    if (!win.enabled) {
      showToast('Ventanilla deshabilitada', 'Esta ventanilla fue cerrada desde Supervisión.', 'warning');
      return;
    }
    if (win.currentTicketCode) {
      showToast('Atención en curso', `Finaliza primero el turno ${win.currentTicketCode} antes de pausar tu ventanilla.`, 'warning');
      return;
    }

    if (win.status === ESTADO_VENTANILLA.PAUSA) {
      win.status = ESTADO_VENTANILLA.DISPONIBLE;
      addAuditLogInternal('VentanillaWorker', `${win.name} reanudó operaciones -> estado DISPONIBLE.`);
      showToast('Ventanilla reanudada', `${win.name} vuelve a estar lista para atender estudiantes.`, 'success');
    } else {
      win.status = ESTADO_VENTANILLA.PAUSA;
      addAuditLogInternal('VentanillaWorker', `${win.name} en PAUSA. Las demás ventanillas activas absorben la cola compartida sin inanición.`);
      showToast('Ventanilla en pausa', `${win.name} quedó en pausa. Las demás ventanillas siguen atendiendo.`, 'info');
    }
    saveState();
  }

  function toggleSupervisorWindow(windowId) {
    const st = getState();
    const win = st.windows.find(w => w.id === windowId);
    if (!win) return;

    if (win.enabled && win.currentTicketCode) {
      showToast('Ventanilla con atención activa', `No se puede deshabilitar ${win.name} mientras atiende el turno ${win.currentTicketCode}.`, 'warning');
      return;
    }

    win.enabled = !win.enabled;
    win.status = win.enabled ? ESTADO_VENTANILLA.DISPONIBLE : ESTADO_VENTANILLA.DESHABILITADA;

    addAuditLogInternal(
      'Supervisor',
      win.enabled
        ? `${win.name} HABILITADA en ConcurrentHashMap -> estado DISPONIBLE.`
        : `${win.name} DESHABILITADA en ConcurrentHashMap. Las ventanillas operativas absorben la cola compartida.`
    );
    showToast(
      win.enabled ? `${win.name} habilitada` : `${win.name} deshabilitada`,
      win.enabled ? 'Ya puede recibir turnos de la cola compartida.' : 'Las demás ventanillas continúan atendiendo sin interrupción.',
      win.enabled ? 'success' : 'warning'
    );
    saveState();
  }

  function deriveTicketInWindow(windowId, targetOfficeId, targetTramite) {
    const st = getState();
    const win = st.windows.find(w => w.id === windowId);
    const current = getWindowCurrentTicket(win);
    if (!win || !current) return { ok: false, reason: 'No hay turno activo para derivar.' };

    if (st.queueCodes.length >= CAPACIDAD_MAXIMA || st.emisionPausada) {
      return { ok: false, reason: 'No hay cupo disponible o la emisión se encuentra pausada.' };
    }

    const originalCode = current.code;
    const studentDni = current.dni;
    const inheritedPriority = current.priority || PRIORIDAD_TURNO.REGULAR;
    const inheritedReason = inheritedPriority === PRIORIDAD_TURNO.PREFERENCIAL ? current.priorityReason : '';
    finishAttentionInternal(win.id, `Derivado a ${targetOfficeId}`);
    const res = emitTicketInternal(
      targetOfficeId,
      targetTramite,
      studentDni,
      `Derivación-${win.name}`,
      inheritedPriority,
      inheritedReason
    );
    saveState();
    return { ...res, originalCode };
  }

  function runConcurrencyBurst(count) {
    const st = getState();
    let admitted = 0;
    let rejected = 0;
    let preferentialAdmitted = 0;
    const beforeCorrelativo = st.atomicCorrelativo;
    const startTs = performance.now();

    for (let i = 0; i < count; i++) {
      const office = OFFICES[i % OFFICES.length];
      const tramite = office.tramites[i % office.tramites.length];
      const isPref = i % 5 === 0;
      const priority = isPref ? PRIORIDAD_TURNO.PREFERENCIAL : PRIORIDAD_TURNO.REGULAR;
      const reason = isPref ? MOTIVOS_PREFERENCIALES[i % MOTIVOS_PREFERENCIALES.length] : '';
      const res = emitTicketInternal(
        office.id,
        tramite,
        '',
        `PoolProductor-${String((i % 16) + 1).padStart(2, '0')}`,
        priority,
        reason
      );
      if (res.ok) {
        admitted++;
        if (isPref) preferentialAdmitted++;
      } else {
        rejected++;
      }
    }

    const elapsed = Math.max(1, Math.round(performance.now() - startTs));
    const noGaps = st.atomicCorrelativo === beforeCorrelativo + admitted;
    saveState();

    return {
      count,
      admitted,
      rejected,
      preferentialAdmitted,
      elapsed,
      noGaps,
      queueLength: st.queueCodes.length,
      correlativo: st.atomicCorrelativo
    };
  }

  function runCancelVsCallRace() {
    const st = getState();
    if (st.queueCodes.length === 0) {
      if (st.emisionPausada) {
        return { ok: false, reason: 'La emisión global está pausada. Reanúdala para crear un turno de prueba.' };
      }
      emitTicketInternal('SEC', 'Constancia de estudios', '70012345', 'TestCarrera-Setup');
    }

    const targetCode = st.queueCodes[0];
    const freeWindows = st.windows.filter(w => w.enabled && w.status === ESTADO_VENTANILLA.DISPONIBLE && !w.currentTicketCode);
    const winA = freeWindows[0] || null;
    const winB = freeWindows[1] || st.windows.find(w => w.id !== (winA ? winA.id : -1));
    const winALabel = winA ? winA.name : 'Ventanilla 02';
    const winBLabel = winB ? winB.name : 'Ventanilla 03';

    const windowWins = winA ? Math.random() < 0.5 : false;

    if (windowWins && winA) {
      callNextInternal(winA.id, true);
      addAuditLogInternal('VentanillaWorker', `${winBLabel} compitió por ${targetCode}: operación OMITIDA (ya asignado exclusivamente a ${winA.name}).`);
      cancelTicketInternal(targetCode, 'Hilo-Cancelar');
      saveState({ chime: true, flash: true });

      return {
        ok: true,
        winner: 'window',
        targetCode,
        winALabel: winA.name,
        winBLabel
      };
    }

    cancelTicketInternal(targetCode, 'Hilo-Cancelar');
    addAuditLogInternal('VentanillaWorker', `${winALabel} detectó ${targetCode} en estado CANCELADO -> OMITIDO (no atendido ni difundido en TV).`);
    addAuditLogInternal('VentanillaWorker', `${winBLabel} detectó ${targetCode} en estado CANCELADO -> OMITIDO (sin colisión).`);
    saveState();

    return {
      ok: true,
      winner: 'cancel',
      targetCode,
      winALabel,
      winBLabel
    };
  }

  function toggleGlobalEmission() {
    const st = getState();
    st.emisionPausada = !st.emisionPausada;
    addAuditLogInternal(
      'Supervisor',
      st.emisionPausada
        ? 'Emisión global PAUSADA. Nuevas solicitudes serán rechazadas con HTTP 503.'
        : 'Emisión global REANUDADA. Recepción normal habilitada.'
    );
    showToast(
      st.emisionPausada ? 'Emisión pausada' : 'Emisión reanudada',
      st.emisionPausada ? 'Se rechazarán nuevas solicitudes con HTTP 503.' : 'Los estudiantes pueden volver a sacar turnos.',
      st.emisionPausada ? 'warning' : 'success'
    );
    saveState();
    return st.emisionPausada;
  }

  function executeDailyReset() {
    const st = getState();
    const emisionPausada = !!st.emisionPausada;
    const enEspera = st.queueCodes.length;
    const enAtencion = st.windows.filter(w => w.currentTicketCode !== null).length;

    if (!emisionPausada || enEspera > 0 || enAtencion > 0) {
      addAuditLogInternal('GeneradorTickets', `ReentrantLock BLOQUEÓ reinicio diario (emision_pausada=${emisionPausada}, en_cola=${enEspera}, en_atencion=${enAtencion}).`);
      saveState();
      return { ok: false, emisionPausada, enEspera, enAtencion };
    }

    st.atomicCorrelativo = 0;
    st.queueSeqCounter = 0;
    st.totalEmitidosSesion = 0;
    st.totalRechazados503 = 0;
    st.totalRechazados409 = 0;
    st.preferencialesSeguidos = 0;
    st.adelantosAntiInanicion = 0;
    st.qrValidatedCodes = {};
    st.completedCodes = [];
    st.cancelledCodes = [];
    st.ticketsByCode = {};
    st.issuedFullCodes = [];
    st.queueCodes = [];
    st.lastCalled = null;
    st.windows.forEach(w => { w.history = []; });

    addAuditLogInternal('GeneradorTickets', 'lockReinicio.lock() -> Correlativo reiniciado a 000 con 0 turnos activos -> unlock().');
    saveState();
    return { ok: true };
  }

  function setAutoWorkersActive(enabled) {
    const st = getState();
    st.autoWorkersActive = !!enabled;
    addAuditLogInternal(
      'VentanillaWorker',
      enabled
        ? 'Modo automático INICIADO: hilos consumidores procesando LinkedBlockingQueue cada ~1.2 s.'
        : 'Modo automático DETENIDO. Operación manual restaurada.'
    );
    saveState();
  }

  function runAutoWorkerTick() {
    const st = getState();
    if (!st.autoWorkersActive) return false;

    const activeWindows = st.windows.filter(
      w => w.enabled && w.status !== ESTADO_VENTANILLA.PAUSA && w.status !== ESTADO_VENTANILLA.DESHABILITADA
    );
    if (activeWindows.length === 0) return false;

    let changed = false;
    let calledAny = false;
    const shuffled = [...activeWindows].sort(() => Math.random() - 0.5);

    for (const win of shuffled) {
      if (win.status === ESTADO_VENTANILLA.ATENDIENDO) {
        if (finishAttentionInternal(win.id)) changed = true;
      } else if (win.status === ESTADO_VENTANILLA.LLAMANDO) {
        if (startAttentionInternal(win.id)) changed = true;
      } else if (win.status === ESTADO_VENTANILLA.DISPONIBLE && st.queueCodes.length > 0) {
        const res = callNextInternal(win.id, true);
        if (res.ok) {
          changed = true;
          calledAny = true;
        }
      }
    }

    if (changed) {
      saveState({ chime: calledAny, flash: calledAny });
    }
    return changed;
  }

  function clearAuditLog() {
    const st = getState();
    st.auditLog = [];
    addAuditLogInternal('Supervisor', 'Vista de bitácora limpiada por el operador.');
    saveState();
  }

  // =========================================================================
  // COMPONENTES UI COMPARTIDOS (TOASTS, MODALES, INSIGNIAS)
  // =========================================================================
  function showToast(title, message, type = 'info') {
    const container = document.getElementById('toast-container');
    if (!container) return;

    const borders = {
      success: 'border-l-lnv-green',
      error: 'border-l-lnv-red',
      warning: 'border-l-lnv-amber',
      info: 'border-l-lnv-navy'
    };
    const toast = document.createElement('div');
    toast.className = `pointer-events-auto rounded-lg bg-white border border-lnv-border border-l-4 ${borders[type] || borders.info} shadow-elevated p-3.5 transition-all duration-300`;
    toast.innerHTML = `
      <div class="flex items-start justify-between gap-2">
        <div>
          <p class="text-xs font-bold text-lnv-navy">${escapeHtml(title)}</p>
          <p class="text-xs text-lnv-muted mt-0.5 leading-snug">${escapeHtml(message)}</p>
        </div>
        <button type="button" onclick="this.parentElement.parentElement.remove()" class="text-lnv-slate hover:text-lnv-ink">
          <svg class="w-3.5 h-3.5" fill="none" stroke="currentColor" stroke-width="2" viewBox="0 0 24 24"><path stroke-linecap="round" stroke-linejoin="round" d="M6 18L18 6M6 6l12 12"/></svg>
        </button>
      </div>
    `;
    container.appendChild(toast);
    setTimeout(() => {
      toast.style.opacity = '0';
      toast.style.transform = 'translateY(6px)';
      setTimeout(() => toast.remove(), 250);
    }, 3800);
  }

  function openModal(title, htmlBody, confirmText, btnClass, onConfirm) {
    const modal = document.getElementById('custom-modal');
    if (!modal) return;
    document.getElementById('modal-title').textContent = title;
    document.getElementById('modal-body').innerHTML = htmlBody;
    const confirmBtn = document.getElementById('modal-confirm-btn');
    confirmBtn.textContent = confirmText;
    confirmBtn.className = `px-4 py-2 rounded-lg text-white text-xs font-semibold transition ${btnClass}`;
    pendingModalConfirm = onConfirm;
    confirmBtn.onclick = () => {
      const fn = pendingModalConfirm;
      closeModal();
      if (typeof fn === 'function') fn();
    };
    modal.classList.remove('hidden');
    modal.classList.add('flex');
  }

  function closeModal() {
    const modal = document.getElementById('custom-modal');
    if (!modal) return;
    modal.classList.add('hidden');
    modal.classList.remove('flex');
    pendingModalConfirm = null;
  }

  function getWindowBadgeHtml(status) {
    switch (status) {
      case ESTADO_VENTANILLA.DISPONIBLE:
        return `<span class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-bold bg-lnv-greenSoft text-lnv-greenDark border border-lnv-greenBorder"><span class="w-1.5 h-1.5 rounded-full bg-lnv-green"></span>Disponible</span>`;
      case ESTADO_VENTANILLA.LLAMANDO:
        return `<span class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-bold bg-lnv-amberSoft text-amber-800 border border-amber-300"><span class="w-1.5 h-1.5 rounded-full bg-lnv-amber animate-ping"></span>Llamando</span>`;
      case ESTADO_VENTANILLA.ATENDIENDO:
        return `<span class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-bold bg-lnv-infoSoft text-lnv-info border border-blue-200"><span class="w-1.5 h-1.5 rounded-full bg-lnv-info"></span>Atendiendo</span>`;
      case ESTADO_VENTANILLA.DESHABILITADA:
        return `<span class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-bold bg-lnv-redSoft text-lnv-red border border-red-200"><span class="w-1.5 h-1.5 rounded-full bg-lnv-red"></span>Deshabilitada</span>`;
      case ESTADO_VENTANILLA.PAUSA:
      default:
        return `<span class="inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-xs font-bold bg-slate-100 text-lnv-muted border border-lnv-border"><span class="w-1.5 h-1.5 rounded-full bg-lnv-slate"></span>En pausa</span>`;
    }
  }

  function getTicketStatusBadgeHtml(status, windowId) {
    switch (status) {
      case 'EN_COLA':
        return `<span class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-bold bg-lnv-navySoft text-lnv-navy border border-lnv-border">En espera</span>`;
      case 'LLAMANDO':
        return `<span class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-bold bg-lnv-amberSoft text-amber-800 border border-amber-300">Te llaman en Ventanilla 0${windowId}</span>`;
      case 'ATENDIENDO':
        return `<span class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-bold bg-lnv-infoSoft text-lnv-info border border-blue-200">En atención · Ventanilla 0${windowId}</span>`;
      case 'FINALIZADO':
        return `<span class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-bold bg-lnv-greenSoft text-lnv-greenDark border border-lnv-greenBorder">Atención finalizada</span>`;
      case 'CANCELADO':
        return `<span class="inline-flex items-center gap-1.5 px-3 py-1 rounded-full text-xs font-bold bg-lnv-redSoft text-lnv-red border border-red-200">Turno cancelado</span>`;
      default:
        return '';
    }
  }

  function getPriorityBadgeHtml(priority, compact = false) {
    if (priority === PRIORIDAD_TURNO.PREFERENCIAL) {
      return compact
        ? `<span class="inline-flex items-center gap-1 px-1.5 py-0.5 rounded bg-lnv-amberSoft text-amber-900 border border-amber-300 text-[10px] font-bold">Pref.</span>`
        : `<span class="inline-flex items-center gap-1 px-2.5 py-0.5 rounded-full bg-lnv-amberSoft text-amber-900 border border-amber-300 text-[11px] font-bold">Atención Preferencial</span>`;
    }
    return compact
      ? `<span class="inline-flex items-center px-1.5 py-0.5 rounded bg-slate-100 text-lnv-slate border border-lnv-border text-[10px] font-semibold">Regular</span>`
      : `<span class="inline-flex items-center px-2.5 py-0.5 rounded-full bg-slate-100 text-lnv-muted border border-lnv-border text-[11px] font-semibold">Atención Regular</span>`;
  }

  // =========================================================================
  // SOPORTE QR LOCAL + PUENTE DUAL CON SERVIDOR JAVA 21 (/api/*)
  // =========================================================================
  let javaBackendActive = false;
  let javaMysqlConnected = false;
  let backendPollStarted = false;

  function buildQrPayload(ticket) {
    if (!ticket) return '';
    if (ticket.qrPayload) return ticket.qrPayload;
    return `LNV|${ticket.code}|${ticket.fullCode}|${ticket.officeId}|${ticket.priority}|LOCAL`;
  }

  function buildQrPreviewSvg(text) {
    const str = String(text || 'LNV');
    const size = 21;
    let hash = 2166136261;
    for (let i = 0; i < str.length; i++) {
      hash ^= str.charCodeAt(i);
      hash = Math.imul(hash, 16777619);
    }
    const isFinder = (r, c) =>
      (r < 7 && c < 7) || (r < 7 && c >= size - 7) || (r >= size - 7 && c < 7);
    const finderPixel = (r, c, r0, c0) => {
      const dr = r - r0;
      const dc = c - c0;
      if (dr === 0 || dr === 6 || dc === 0 || dc === 6) return true;
      if (dr >= 2 && dr <= 4 && dc >= 2 && dc <= 4) return true;
      return false;
    };

    let rects = '';
    for (let r = 0; r < size; r++) {
      for (let c = 0; c < size; c++) {
        let on = false;
        if (r < 7 && c < 7) on = finderPixel(r, c, 0, 0);
        else if (r < 7 && c >= size - 7) on = finderPixel(r, c, 0, size - 7);
        else if (r >= size - 7 && c < 7) on = finderPixel(r, c, size - 7, 0);
        else if (!isFinder(r, c)) {
          const bitSeed = (hash ^ (r * 31 + c * 17 + str.charCodeAt((r + c) % str.length))) >>> 0;
          on = (bitSeed & 1) === 1;
        }
        if (on) {
          rects += `<rect x="${c + 1}" y="${r + 1}" width="1" height="1" fill="#132F5B"/>`;
        }
      }
    }
    return `<svg viewBox="0 0 ${size + 2} ${size + 2}" class="w-28 h-28 mx-auto rounded-lg border border-lnv-border bg-white p-1" role="img" aria-label="Código QR de turno">${rects}</svg>`;
  }

  function validateQrLocal(input) {
    const st = getState();
    const raw = String(input || '').trim();
    if (!raw) {
      return { ok: true, estado: 'INVALIDO_O_ALTERADO', codigoTurno: null, detalle: 'Ingresa un código de turno o contenido QR.' };
    }

    let code = raw.toUpperCase();
    if (raw.startsWith('LNV|')) {
      const parts = raw.split('|');
      if (parts.length !== 6) {
        return { ok: true, estado: 'INVALIDO_O_ALTERADO', codigoTurno: null, detalle: 'Formato de payload QR inválido.' };
      }
      code = parts[1].toUpperCase();
    }

    const ticket = st.ticketsByCode[code];
    if (!ticket || ticket.status === 'CANCELADO') {
      return {
        ok: true,
        estado: 'CANCELADO_O_NO_AUTORIZADO',
        codigoTurno: code,
        detalle: ticket ? 'Turno cancelado: acceso no autorizado.' : 'El turno no existe en la sesión activa.'
      };
    }

    st.qrValidatedCodes = st.qrValidatedCodes || {};
    const prev = st.qrValidatedCodes[code] || 0;
    if (prev >= 1) {
      st.qrValidatedCodes[code] = prev + 1;
      addAuditLogInternal('ServicioQR', `Validación QR (${code}): DUPLICADO (lectura #${prev + 1}).`);
      saveState();
      return {
        ok: true,
        estado: 'DUPLICADO',
        codigoTurno: code,
        detalle: `QR ya validado anteriormente (lectura #${prev + 1}).`
      };
    }

    st.qrValidatedCodes[code] = 1;
    addAuditLogInternal('ServicioQR', `Validación QR (${code}): VALIDO · Estado ${ticket.status}.`);
    saveState();
    return {
      ok: true,
      estado: 'VALIDO',
      codigoTurno: code,
      detalle: `QR auténtico · Estado actual del turno: ${ticket.status}`
    };
  }

  async function fetchBackendState() {
    if (typeof fetch !== 'function' || typeof location === 'undefined') return false;
    if (!location.protocol.startsWith('http') || location.hostname.endsWith('github.io')) return false;

    try {
      const resp = await fetch('/api/estado', { cache: 'no-store', credentials: 'same-origin' });
      if (!resp.ok) return false;
      const data = await resp.json();
      if (!data || data.backend !== 'JAVA21') return false;

      const firstConnection = !javaBackendActive;
      javaBackendActive = true;
      javaMysqlConnected = !!data.mysqlConectado;
      if (firstConnection) {
        clearInterval(localSyncTimer);
      }

      const incomingVersion = data.version || 0;
      const remoteChime = (data.chimeSeq || 0) > lastSeenChimeSeq;
      const changed = firstConnection || incomingVersion !== lastSeenVersion;

      if (!changed && !remoteChime) {
        return true;
      }

      sharedState = normalizeLoadedState(data);
      lastSeenVersion = incomingVersion;
      lastSeenChimeSeq = data.chimeSeq || 0;

      notifyListeners({
        isRemote: !firstConnection,
        chime: remoteChime,
        flash: remoteChime
      });
      return true;
    } catch (err) {
      return false;
    }
  }

  function startBackendDetection() {
    if (backendPollStarted || typeof fetch !== 'function' || typeof location === 'undefined') return;
    if (!location.protocol.startsWith('http') || location.hostname.endsWith('github.io')) return;
    backendPollStarted = true;

    fetchBackendState().then(connected => {
      if (connected) {
        setInterval(fetchBackendState, 700);
      }
    });
  }

  async function postApiForm(endpoint, params = {}) {
    const body = new URLSearchParams();
    Object.entries(params).forEach(([k, v]) => {
      if (v !== undefined && v !== null) body.append(k, String(v));
    });
    const resp = await fetch(endpoint, {
      method: 'POST',
      credentials: 'same-origin',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded;charset=UTF-8' },
      body: body.toString()
    });
    const data = await resp.json();
    await fetchBackendState();
    return { httpStatus: resp.status, ...data };
  }

  const actions = {
    async emitTicket(officeId, tramite, dni, source, priority, priorityReason) {
      if (!javaBackendActive) {
        return emitTicketCore(officeId, tramite, dni, source, priority, priorityReason);
      }
      const r = await postApiForm('/api/turnos', { officeId, tramite, dni, source, priority, priorityReason });
      if (r.ok) return r;
      const existingTicket = r.existingCode ? getTicket(r.existingCode) : null;
      return { ok: false, status: r.status || r.httpStatus, reason: r.reason || 'Error al emitir', existingTicket };
    },
    async cancelTicket(code, actor) {
      if (!javaBackendActive) return cancelTicketCore(code, actor);
      return postApiForm('/api/turnos/cancelar', { code, actor });
    },
    async callNext(windowId) {
      if (!javaBackendActive) return callNextInWindow(windowId);
      const r = await postApiForm('/api/ventanillas/llamar', { windowId });
      if (!r.ok && r.reason) showToast('Ventanilla', r.reason, 'info');
      return !!r.ok;
    },
    async recallCurrent(windowId) {
      if (!javaBackendActive) { recallCurrentInWindow(windowId); return; }
      await postApiForm('/api/ventanillas/rellamar', { windowId });
      showToast('Llamado repetido', 'Se volvió a anunciar el turno en la pantalla del hall.', 'info');
    },
    async startAttention(windowId) {
      if (!javaBackendActive) { startAttentionInWindow(windowId); return; }
      await postApiForm('/api/ventanillas/iniciar', { windowId });
    },
    async finishAttention(windowId) {
      if (!javaBackendActive) return finishAttentionInWindow(windowId);
      return postApiForm('/api/ventanillas/finalizar', { windowId });
    },
    async cancelWindowTicket(windowId, reason) {
      if (!javaBackendActive) return cancelWindowTicket(windowId, reason);
      return postApiForm('/api/ventanillas/cancelar', { windowId, reason });
    },
    async reclassifyToRegular(windowId, reason) {
      if (!javaBackendActive) return reclassifyToRegularInWindow(windowId, reason);
      const r = await postApiForm('/api/ventanillas/reclasificar', { windowId, reason });
      return r.ok ? { ok: true, ticket: { code: 'Turno' }, position: r.position } : r;
    },
    async deriveTicket(windowId, targetOfficeId, targetTramite) {
      if (!javaBackendActive) return deriveTicketInWindow(windowId, targetOfficeId, targetTramite);
      return postApiForm('/api/ventanillas/derivar', { windowId, targetOfficeId, targetTramite });
    },
    async togglePauseWindow(windowId) {
      if (!javaBackendActive) { togglePauseWindow(windowId); return; }
      await postApiForm('/api/ventanillas/pausar', { windowId });
    },
    async toggleSupervisorWindow(windowId) {
      if (!javaBackendActive) { toggleSupervisorWindow(windowId); return; }
      await postApiForm('/api/ventanillas/habilitar', { windowId });
    },
    async toggleGlobalEmission() {
      if (!javaBackendActive) return toggleGlobalEmission();
      const r = await postApiForm('/api/supervisor/emision', {});
      return !!r.emisionPausada;
    },
    async runConcurrencyBurst(count) {
      if (!javaBackendActive) return runConcurrencyBurst(count);
      return postApiForm('/api/supervisor/rafaga', { count });
    },
    async runCancelVsCallRace() {
      if (!javaBackendActive) return runCancelVsCallRace();
      return postApiForm('/api/supervisor/carrera', {});
    },
    async executeDailyReset() {
      if (!javaBackendActive) return executeDailyReset();
      return postApiForm('/api/supervisor/reiniciar', {});
    },
    async clearAuditLog() {
      if (!javaBackendActive) { clearAuditLog(); return; }
      await postApiForm('/api/supervisor/limpiar-bitacora', {});
    },
    async validateQr(codigoOrPayload) {
      const clean = String(codigoOrPayload || '').trim();
      const params = clean.startsWith('LNV|') ? { payload: clean } : { codigo: clean };
      if (!javaBackendActive) return validateQrLocal(clean);
      return postApiForm('/api/qr/validar', params);
    },
    async validateQrImage(blobOrFile, isLiveScan = false) {
      if (!blobOrFile) {
        return { ok: false, estado: 'INVALIDO_O_ALTERADO', detalle: 'No se seleccionó ninguna imagen.' };
      }
      if (javaBackendActive) {
        const resp = await fetch('/api/qr/validar-imagen' + (isLiveScan ? '?scan=1' : ''), {
          method: 'POST',
          headers: { 'Content-Type': blobOrFile.type || 'application/octet-stream' },
          body: blobOrFile
        });
        const data = await resp.json();
        if (!data.sinQr) {
          await fetchBackendState();
        }
        return data;
      }
      if (typeof global.BarcodeDetector === 'function' && typeof global.createImageBitmap === 'function') {
        try {
          const detector = new global.BarcodeDetector({ formats: ['qr_code'] });
          const bmp = await global.createImageBitmap(blobOrFile);
          const found = await detector.detect(bmp);
          if (bmp && typeof bmp.close === 'function') bmp.close();
          if (found && found.length > 0 && found[0].rawValue) {
            return validateQrLocal(found[0].rawValue);
          }
          return isLiveScan
            ? { ok: true, sinQr: true, estado: 'SIN_QR' }
            : { ok: true, estado: 'INVALIDO_O_ALTERADO', codigoTurno: null, detalle: 'No se detectó código QR en la imagen.' };
        } catch (err) {
          return { ok: false, estado: 'INVALIDO_O_ALTERADO', detalle: 'Error al leer imagen QR en el navegador.' };
        }
      }
      return {
        ok: false,
        estado: 'INVALIDO_O_ALTERADO',
        detalle: 'La lectura de imagen requiere el servidor Java 21 (ZXing) o un navegador compatible con BarcodeDetector.'
      };
    }
  };

  startBackendDetection();

  // Exponer API pública limpia en LNVTurnoCore
  global.LNVTurnoCore = {
    CAPACIDAD_MAXIMA,
    ESTADO_VENTANILLA,
    PRIORIDAD_TURNO,
    MOTIVOS_PREFERENCIALES,
    OFFICES,
    INTRANET_USERS,
    LNV_CREST_SVG,
    toMs,
    formatDateCompact,
    formatTime,
    formatDuration,
    escapeHtml,
    getOfficeById,
    getState,
    getTicket,
    findActiveTicketByDni,
    getQueueTickets,
    getWindowCurrentTicket,
    getStudentPrefs,
    saveStudentPrefs,
    isSoundEnabled,
    setSoundEnabled,
    isStudentSoundEnabled,
    setStudentSoundEnabled,
    getIntranetSession,
    loginIntranet,
    logoutIntranet,
    subscribeSync,
    unlockAudio,
    playInstitutionalChime,
    playStudentAlertChime,
    emitTicketCore,
    cancelTicketCore,
    cancelWindowTicket,
    reclassifyToRegularInWindow,
    callNextInWindow,
    recallCurrentInWindow,
    startAttentionInWindow,
    finishAttentionInWindow,
    togglePauseWindow,
    toggleSupervisorWindow,
    deriveTicketInWindow,
    runConcurrencyBurst,
    runCancelVsCallRace,
    toggleGlobalEmission,
    executeDailyReset,
    setAutoWorkersActive,
    runAutoWorkerTick,
    clearAuditLog,
    addAuditLog: (c, d) => {
      getState();
      addAuditLogInternal(c, d);
      saveState();
    },
    showToast,
    openModal,
    closeModal,
    getWindowBadgeHtml,
    getTicketStatusBadgeHtml,
    getPriorityBadgeHtml,
    buildQrPayload,
    buildQrPreviewSvg,
    validateQrLocal,
    isJavaBackendActive: () => javaBackendActive,
    isMysqlConnected: () => javaMysqlConnected,
    actions
  };
})(window);
