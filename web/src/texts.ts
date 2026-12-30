/** Every text of the web. The ones of the states are those of docs/decisiones.md, word for word. */
import type { AlarmState, ErrorCode, Notice, RefusalReason } from '@wake/contract';
import type { Expectation, StepName } from './logic/alarms.ts';

export const STATE: Record<AlarmState, string> = {
  sent: 'Enviando',
  awaiting_approval: 'Esperando que la acepte',
  stored: 'Lista en su celular',
  ringing: 'Sonando',
  paused_between_rounds: 'Nadie la apagó todavía. Volverá a sonar',
  stopped: 'La apagó. Aún no ha confirmado que despertó',
  awake: 'Confirmó que despertó',
  no_answer: 'Sonó y nadie la apagó. Llámale',
  late: 'No ha llegado. Llámale',
  not_delivered: 'No llegó. Ya no sonará',
  unconfirmed: 'Debió sonar, pero su celular no lo confirma. Llámale',
  not_rung: 'No sonó. Llámale',
  cancel_pending: 'Cancelación pendiente: aún puede sonar',
  cancelled: 'Cancelada',
  unavailable: 'No disponible ahora',
};
/** One that repeats only says this when it is on the phone (D50). */
export const REPEAT_STORED = 'Programada';

/** Under the state. Never more than what the phone confirmed, and nothing about what comes after "La apagó" (D29). */
export const DETAIL = {
  now: {
    sent: 'Esperando respuesta de su celular.',
    stored: 'Su celular ya la recibió. Puede tardar unos segundos en sonar.',
  },
  at: {
    sent: 'Su celular todavía no confirma que la guardó.',
    stored: 'Está guardada en su celular y no necesita internet para sonar.',
  },
  repeat: {
    sent: 'Su celular todavía no confirma que la guardó.',
    stored: 'Ya la aceptó. Aquí no se ve el resultado de cada día.',
    awaiting_approval: 'Las que se repiten siempre hay que aceptarlas. Hasta entonces no suena.',
    unavailable: 'Por ahora no cuentes con que suene.',
  },
  any: {
    awaiting_approval: 'Si no la acepta, no sonará.',
    ringing: 'Si no la apaga, su celular vuelve a sonar solo.',
    paused_between_rounds: 'Su celular hace una pausa entre una ronda y otra.',
    stopped: 'Apagarla no confirma que se levantó.',
    awake: 'Lo confirmó en su celular.',
    no_answer: 'Terminaron todas las rondas.',
    not_delivered: 'Su celular no la recibió a tiempo. Puede estar apagado o sin internet.',
    unconfirmed: 'Puede haberse apagado o quedado sin internet.',
    not_rung: 'La tenía guardada, pero no pudo sonar.',
    cancel_pending: 'Su celular aún no confirma que la quitó.',
    cancelled: 'Su celular confirmó que ya no sonará.',
    unavailable: 'No cuentes con que suene.',
  } as Partial<Record<AlarmState, string>>,
  late: (until: string) => `Su celular no contesta. Todavía puede sonar hasta las ${until}.`,
};

export const STEP: Record<StepName, string> = { sent: 'Enviada', stored: 'Lista en su celular', ringing: 'Sonando', stopped: 'La apagó', awake: 'Confirmó que despertó' };

const many = (n: number, one: string, more: string): string => `${n} ${n === 1 ? one : more}`;

export const T = {
  nav: { alarms: 'Alarmas', friends: 'Amigos', activity: 'Actividad', settings: 'Ajustes', new: 'Nueva alarma', main: 'Principal', skip: 'Ir al contenido', unread: (n: number) => many(n, 'aviso', 'avisos') },
  common: {
    cancel: 'Cancelar', close: 'Cerrar', back: 'Volver', save: 'Guardar', retry: 'Reintentar', edit: 'Editar', change: 'Cambiar', delete: 'Quitar', next: 'Continuar', done: 'Listo', copy: 'Copiar', copied: 'Copiado', share: 'Compartir',
    loading: 'Cargando', optional: 'opcional', me: 'Yo', someone: 'Alguien que ya no está en tu lista', noCopy: 'No se pudo copiar. Selecciónalo y cópialo a mano.',
    onlyWeb: 'Desde la web puedes despertar a tus amigos. Para que te despierten a ti hace falta la app de Android.',
  },
  offline: {
    banner: (time: string) => `Sin conexión. Esto es lo que se sabía a las ${time}.`,
    title: 'Sin conexión',
    body: 'No se puede ver el estado de tus alarmas hasta que vuelva internet. Las que ya están guardadas en un celular suenan igual.',
    wake: 'Sin conexión no se puede despertar a nadie. No se guarda para después.',
    action: 'Para esto hace falta conexión.',
  },
  broken: { title: 'Esta página quedó desactualizada', body: 'El servidor respondió algo que esta versión no entiende. Recarga para usar la nueva.', reload: 'Recargar' },
  entry: {
    title: 'Despierta a un amigo desde el navegador',
    lead: 'Pones una alarma aquí y suena en su celular Android, si te dio permiso.',
    name: 'Tu nombre', nameHelp: 'Es el que verá tu amigo cuando suene la alarma.', start: 'Empezar', needName: 'Escribe tu nombre.',
    limitTitle: 'En la web no se te puede despertar',
    limit: 'Desde aquí solo pones alarmas a otros. Para recibirlas necesitas la app en un celular Android.',
    keep: 'Tu cuenta queda en este navegador. Si borras sus datos o cierras la sesión sin tenerla abierta en otro sitio, tendrás que vincularte otra vez.',
    haveApp: 'Ya tengo cuenta', haveAppHelp: 'Ábrela con un código', haveInvite: 'Tengo un código de invitación', haveInviteHelp: 'Primero escribe tu nombre',
    invited: 'Te invitaron a vincularte', invitedLead: 'Escribe tu nombre para ver quién te invita. Todavía no se acepta nada.',
    closed: { phone: 'Tu sesión se cerró. Vuelve a abrirla con tu celular.', alone: 'Tu sesión se cerró. Si tienes la cuenta abierta en otro navegador, ábrela desde ahí. Si no, crea una nueva y vuelve a vincularte.' },
    left: 'Cerraste la sesión.', deleted: 'Tu cuenta se borró.',
    chosenCode: 'Al entrar podrás escribir el código.',
  },
  login: {
    title: 'Abrir mi cuenta aquí', lead: 'Lee este código con la app, en Ajustes, y apruébalo en tu celular.',
    qr: 'Código para abrir tu cuenta en este navegador', waiting: 'Esperando a que lo apruebes', left: (span: string) => `Vence en ${span}`, expired: 'El código venció.', renew: 'Crear otro',
    noPhone: 'Si solo usas la web, copia el código y pégalo en el otro navegador, en Ajustes, «Abrir en otro aparato».', copy: 'Copiar código',
  },
  alarms: {
    title: 'Alarmas', wakeNow: 'Despertar ahora', running: 'En curso', scheduled: 'Programadas', mine: 'Para ti, en tu celular', wake: 'Despertar', propose: 'Proponer', details: 'Ver',
    empty: 'Nada programado', emptyBody: 'Las alarmas que pongas a tus amigos aparecerán aquí.', withText: 'con mensaje', of: (n: number, all: number) => `${n} de ${all}`,
    forMany: (names: string) => `Para ${names}`,
  },
  incoming: { waiting: 'Acéptala o recházala. Aceptar solo se puede en tu celular.', ring: 'Sonará en tu celular', from: (name: string) => `De ${name}`, own: 'Tuya, se repite', decline: 'Rechazar', remove: 'Quitar', declined: 'Alarma rechazada', ask: '¿Rechazar esta alarma?', askBody: 'Tu celular la quitará en cuanto reciba el cambio. Quien la puso verá «No disponible ahora».', askRepeat: 'Se quitan todos los días que faltan, en cuanto tu celular reciba el cambio. Quien la puso puede tardar unas horas en verlo.',
    skip: 'Saltar la próxima', skipAsk: (day: string) => `¿Saltar la de ${day}?`, skipBody: 'Las demás siguen igual y no se le avisa a quien la puso. Vale en cuanto tu celular reciba el cambio. Deshacerlo solo se puede en tu celular.', skipYes: 'Saltar', skipped: (day: string) => `Se salta: ${day}` },
  ready: { yes: 'Listo', no: 'Sin señal reciente', outside: 'Fuera de su horario', schedule: (a: string, b: string) => (a === '00:00' && b === '24:00' ? 'a cualquier hora' : `${a} a ${b}`), asks: 'Acepta cada alarma', none: 'Aún no te da permiso' },
  wake: {
    title: (names: string) => `¿Despertar a ${names} ahora?`,
    body: 'Suena aunque su celular esté en silencio. Puede tardar unos segundos en llegar.', bodyMany: 'Suena aunque sus celulares estén en silencio. Puede tardar unos segundos en llegar.',
    confirm: (names: string) => `Despertar a ${names}`, confirmMany: (n: number) => `Despertar a los ${n}`, sending: 'Enviando',
    left: (n: number) => (n === 0 ? 'Ya usaste los intentos de hoy.' : `Te ${n === 1 ? 'queda 1 intento' : `quedan ${n} intentos`} hoy.`),
    notReady: 'Su celular no ha dado señal hace poco. Puede que no llegue.', maybeOutside: (range: string) => `Su horario es de ${range}. Si está en tu misma zona, ahora se rechazará.`,
    message: 'Mensaje', messageHelp: 'Lo verá al desbloquear el celular.', noText: 'No recibe mensajes.',
    lost: 'Se cortó la conexión y no sabemos si salió. No se volverá a enviar solo. Cuando vuelva la red, mira aquí antes de repetir.',
    own: 'Para algo importante, que ponga también su propia alarma.',
  },
  track: {
    title: (name: string) => `Despertar a ${name}`, titleAt: (name: string) => `Alarma para ${name}`, steps: 'Seguimiento', again: 'Despertar otra vez', cancel: 'Cancelar alarma',
    number: { phone: 'La web no guarda teléfonos: búscalo en tus contactos.', computer: 'El número está solo en tu celular.' },
    message: 'Lo verá al desbloquear', messageKept: 'Lleva un mensaje', messageKeptBody: 'Solo se puede leer en su celular.',
    yourTime: (time: string) => `${time} en tu zona`, theirTime: 'Hora del celular de quien la recibe', in: (span: string) => `en ${span}`,
    repeatEnds: (day: string) => `Termina sola: ${day}`, gone: 'Esta alarma ya no está en la lista', goneBody: 'Los resultados se ocultan 2 horas después de terminar.',
    group: (n: number) => `${n} personas`, cancelAll: 'Cancelar todas', cancelAsk: '¿Cancelar esta alarma?', cancelAskMany: '¿Cancelar todas?', cancelBody: 'Hasta que su celular lo confirme, todavía puede sonar.', cancelYes: 'Sí, cancelar', cancelSent: 'Cancelación enviada. Sigue sonando hasta que su celular la reciba.', keep: 'No',
    repeatNote: 'Si deja de estar disponible, puede tardar unas horas en verse aquí.',
    recreate: 'Para cambiarla, cancélala y crea otra: ya la aceptó como está.',
  },
  form: {
    title: 'Nueva alarma', editTitle: 'Editar alarma', hour: 'Hora', minute: 'Minutos', half: 'Mitad del día', am: 'a. m.', pm: 'p. m.', theirs: 'Hora del celular de quien la recibe',
    who: 'Para quién', myself: 'mí', groups: 'Grupos', when: 'Cuándo', today: 'Hoy', tomorrow: 'Mañana', other: 'Otro día', date: 'Fecha', repeat: 'Repetir', once: 'Una vez', message: 'Mensaje', placeholder: 'Por ejemplo: exposición de Redes', left: (n: number) => `Quedan ${n}`,
    what: 'Qué va a pasar', pick: 'Elige al menos a una persona.', nobody: 'Todavía nadie te ha dado permiso para ponerle alarmas.',
    save: (names: string) => `Guardar para ${names}`, saveMany: (n: number) => `Guardar para ${n}`, saveNone: 'Guardar', saveEdit: 'Guardar cambios', past: 'Esa hora ya pasó en tu reloj.',
    keepText: 'Esta alarma lleva un mensaje. Aquí no se puede leer.', changeText: 'Escribir otro', removeText: 'Quitar mensaje', textRemoved: 'El mensaje se quitará al guardar.',
    created: 'Alarma enviada', saved: 'Cambio enviado', partly: (names: string) => `Ya se envió a ${names}. Falta quien aparece abajo.`, none: 'No se envió a nadie.', editNote: 'Hasta que su celular confirme el cambio, puede sonar a la hora anterior.',
    weekdays: ['Lunes', 'Martes', 'Miércoles', 'Jueves', 'Viernes', 'Sábado', 'Domingo'], letters: ['L', 'M', 'X', 'J', 'V', 'S', 'D'],
  },
  friends: {
    title: 'Amigos', link: 'Vincular', can: 'Puedes despertar', cannot: 'Vinculados, sin permiso todavía', groups: 'Grupos', newGroup: 'Nuevo grupo', they: 'Pueden despertarte', pending: 'Por confirmar', invites: 'Invitaciones sin usar', until: (time: string) => `Vence ${time}`, cancelInvite: 'Anular',
    empty: 'Todavía no tienes amigos vinculados', emptyBody: 'Invita a alguien que tenga la app en su celular Android, o escribe el código que te pasó.', invite: 'Invitar', haveCode: 'Tengo un código',
    chooseNumber: 'Elige el número que te diga', tellNumber: (n: number) => `Dile el número ${n}`, gone: 'Esta persona ya no está en tu lista',
    askPermission: 'Pídele que lo active en la app, en tu ficha.', pauseAll: 'Pausar a todos', paused: 'En pausa', pausedUntil: (time: string) => `En pausa hasta ${time}`, suspended: 'Entró en un celular nuevo. Confírmalo en tu celular.', expires: (day: string) => `Vence: ${day}`,
  },
  friend: {
    rename: 'Cambiar nombre', nameLabel: 'Nombre para ti', nameHelp: (original: string) => `Solo se ve en este navegador. Se vinculó como «${original}».`,
    terms: 'Lo que te permite', now: 'Despertar ahora', nowYes: (n: number) => `Hasta ${many(n, 'vez', 'veces')} al día`, no: 'No', at: 'Alarmas a una hora', atDirect: (n: number) => `Hasta ${n} por día`, atAsk: 'Tiene que aceptar cada una', schedule: 'Horario', scheduleNote: 'Fuera de él tiene que aceptarlas', text: 'Mensajes', textYes: 'Los recibe', textNo: 'No los recibe', left: 'Intentos que te quedan hoy',
    phone: 'Su celular', none: 'Todavía no te ha dado permiso', noneBody: 'Se activa en su app, en tu ficha. Si solo usa la web, no se le puede despertar.',
    grant: 'Lo que le permites', grantBody: 'Aquí solo puedes reducirlo. Para dar o ampliar permisos usa tu celular.', pause: 'Pausar', pauseBody: 'Para reanudar tendrás que hacerlo en tu celular.', pause1: 'Hasta mañana', pauseForever: 'Hasta que yo lo quite', revoke: 'Quitar permiso', revokeAsk: (name: string) => `¿Quitar el permiso a ${name}?`, revokeBody: 'Dejará de poder despertarte. No se le avisa. Para volver a dárselo usa tu celular.',
    remove: 'Quitar de mis amigos', removeAsk: (name: string) => `¿Quitar a ${name}?`, removeBody: 'Se corta el vínculo por tu lado y sus alarmas dejan de sonarte. No se le avisa. Para volver hará falta otra invitación.', removeAlarms: 'Las alarmas que le pusiste siguen en la lista: cancélalas si ya no quieres que suenen.',
    block: 'Bloquear', blockAsk: (name: string) => `¿Bloquear a ${name}?`, blockBody: 'No podrá despertarte ni volver a vincularse contigo. No se le avisa.', blockForever: 'Desbloquear solo se puede desde la app de Android.', blockUndo: 'Puedes desbloquear en Ajustes.',
    newAlarm: 'Nueva alarma', alarms: 'Tus alarmas para esta persona',
  },
  group: {
    title: 'Nuevo grupo', editTitle: 'Editar grupo', name: 'Nombre del grupo', help: 'Es un atajo para elegir a varios. No da permisos y solo está en este navegador.', people: 'Quiénes', count: (n: number) => many(n, 'amigo', 'amigos'), wake: 'Despertar a todos', delete: 'Borrar grupo', needs: 'Escribe un nombre y elige al menos a una persona.',
    skipped: (names: string) => `${names} no entra: no permite que le despierten ahora.`,
  },
  link: {
    inviteTitle: 'Invitar a un amigo', enterTitle: 'Escribir un código', lead: 'Sirve una sola vez. Después los dos confirman un número, y nada queda activo hasta entonces.', byLink: 'Enlace', byCode: 'Código', byQr: 'QR',
    linkHelp: 'Envíaselo por un chat. Si no tiene la app, se abre en su navegador.', codeHelp: 'Díctaselo o escríbeselo. Lo pone en la app o en la web.', qrHelp: 'Que lo lea con su cámara. Se renueva solo mientras esté en pantalla.', qrAlt: 'Código QR con tu invitación', expires: (span: string) => `Vence en ${span}`, expired: 'Venció', another: 'Crear otra invitación',
    tooMany: (n: number) => `Tienes ${n} invitaciones sin usar, que es el máximo. Anula alguna para crear otra.`, tooManyFriends: (n: number) => `Llegaste al máximo de ${n} amigos.`, seeInvites: 'Ver invitaciones',
    waiting: 'Cuando la acepte, aparecerá aquí.', shareText: 'Vincúlate conmigo para ponernos alarmas:',
    code: 'Código o enlace', codePlaceholder: 'XXXX-XXXX', look: 'Ver invitación', bad: 'Ese código no tiene la forma correcta. Son 8 letras y números, o el enlace completo.', isLogin: 'Ese código es para abrir una cuenta, no para vincularse.',
    badLogin: 'Ese código no tiene la forma correcta. Empieza por «d_».',
    seenTitle: (name: string) => `${name} quiere vincularse contigo`, seenBody: 'Acepta solo si tú también hablaste con esta persona. Puede haberse puesto cualquier nombre.', accept: 'Aceptar', reject: 'Ahora no',
    you: (name: string) => `Si ${name} te da permiso, podrás ponerle alarmas.`, themNoPhone: 'No podrá despertarte: en la web no suena nada.', themPhone: (name: string) => `Para que ${name} pueda despertarte a ti, dale permiso después en tu celular.`,
    tellTitle: (name: string) => `Dile este número a ${name}`, tellBody: (name: string) => `Llámale o escríbele. ${name} tiene que elegirlo entre tres. Si se equivoca, se anula y hay que empezar otra vez.`, tellWaiting: (name: string) => `Esperando a que ${name} lo confirme`,
    chooseTitle: (name: string) => `¿Qué número te dice ${name}?`, chooseBody: 'Pregúntale por llamada o chat qué número ve. Si no es quien esperas, recházalo.', choose: (n: number) => `Confirmar el ${n}`, wrong: 'Ese no era. La vinculación se anuló por seguridad: crea otra invitación.', deny: 'No conozco a esta persona',
    done: (name: string) => `Tú y ${name} están vinculados`, open: 'Ver ficha', undone: 'La vinculación se anuló', undoneBody: 'El número elegido no era o alguien la canceló. Pide otra invitación.',
  },
  activity: {
    title: 'Actividad', notices: 'Avisos', running: 'En curso', results: 'Resultados', resultsNote: 'Los resultados se ocultan 2 horas después y se borran a las 24.', empty: 'Sin actividad reciente', emptyBody: 'Aquí verás cómo termina cada alarma que envíes.', dismiss: 'Descartar aviso',
    phone: 'El registro de lo que suena en tu celular está solo en tu celular.', wokeNow: 'Despertar ahora',
  },
  notice: {
    will_not_ring: (name: string) => `La alarma para ${name} ya no está disponible`, not_stored_yet: (name: string) => `El celular de ${name} todavía no tiene la alarma`, still_waiting: (name: string) => `${name} todavía no acepta la alarma`, repeat_ending: (name: string) => `La alarma repetida para ${name} está por terminar. Si quieres seguir, crea otra`,
    grant_expiring: (name: string) => `El permiso de ${name} vence pronto. Renuévalo en tu celular`, person_changed_phone: (name: string) => `${name} entró en un celular nuevo. Confírmalo en el tuyo`,
  } satisfies Record<Notice['kind'], (name: string) => string>,
  settings: {
    title: 'Ajustes', account: 'Cuenta', name: 'Tu nombre', nameNote: 'Quien ya está vinculado contigo sigue viendo el nombre anterior.', look: 'Apariencia', theme: 'Tema', themes: { system: 'Sistema', light: 'Claro', dark: 'Oscuro' }, accent: 'Color', accents: { teal: 'Verde azulado', blue: 'Azul', coral: 'Coral', neutral: 'Neutro' }, clock: 'Reloj', clocks: { 24: '24 horas', 12: '12 horas' },
    sessions: 'Sesiones abiertas', this: 'Este navegador', rings: 'Suena aquí', since: (day: string) => `Desde ${day}`, close: 'Cerrar', closeAsk: (label: string) => `¿Cerrar la sesión de ${label}?`, closeBody: 'Tendrá que volver a entrar.', closeRinger: 'Es el celular que suena: ahí dejarán de sonar las alarmas de tus amigos. Sin otro celular, abrir la cuenta en uno nuevo o borrarla tarda 24 horas.', closed: 'Sesión cerrada',
    elsewhere: 'Abrir en otro aparato', elsewhereBody: 'En el otro aparato elige «Ya tengo cuenta», copia su código y pégalo aquí.', elsewhereCode: 'Código del otro aparato', see: 'Revisar', approveAsk: (label: string) => `¿Abrir tu cuenta en ${label}?`, approveBody: 'Hazlo solo si el código lo creaste tú. Quien lo tenga verá a tus amigos y podrá despertarlos.', approve: 'Abrir ahí', approved: 'Cuenta abierta en el otro aparato', elsewherePhone: 'Se aprueba en tu celular: lee ahí el código del otro aparato.',
    repeats: 'Alarmas repetidas', repeatsTell: 'Cuando deja de estar disponible, avisar a quien la puso', repeatsWhen: { later: 'Más tarde', at_once: 'Al instante' }, repeatsPhone: '«Al instante» se activa desde la app de tu celular.', repeatsAsk: '¿Avisar más tarde?', repeatsBody: 'Quien la puso lo verá a las 21:00 o 2 horas antes de la próxima vez. Para volver a «Al instante» usa la app de tu celular.', repeatsYes: 'Avisar más tarde',
    install: 'Instalar', installBody: 'Queda en la pantalla de inicio y se abre como una app.', installButton: 'Instalar', installIos: 'En iPhone: toca Compartir y luego «Agregar a inicio». La app instalada puede pedirte abrir tu cuenta: usa «Abrir en otro aparato».', installOther: 'Usa la opción «Instalar» o «Agregar a la pantalla de inicio» del menú de tu navegador.', installed: 'Ya está instalada en este aparato.',
    blocked: 'Bloqueados', unblock: 'Desbloquear', unblockAsk: (name: string) => `¿Desbloquear a ${name}?`, unblockBody: 'Podrá volver a vincularse contigo si le das una invitación nueva. No se le avisa.', data: 'Qué se guarda', leave: 'Cerrar sesión', leaveAsk: '¿Cerrar la sesión?', leaveAlone: 'No tienes la cuenta abierta en ningún otro sitio: la perderás, y tendrás que vincularte otra vez.', leaveOther: 'Se borran de este navegador los grupos y los nombres que pusiste.',
    cut: 'Cortar todo', cutBody: 'Pausa a todos los que pueden despertarte y cierra todas las sesiones web, también esta.', cutAsk: '¿Cortar todo?', cutYes: 'Cortar todo',
    pauseAllAsk: '¿Pausar a todos?', pauseAllBody: 'Nadie podrá despertarte. Para reanudar tendrás que hacerlo en tu celular.',
    delete: 'Borrar cuenta', deleteAsk: '¿Borrar tu cuenta?', deleteBody: 'Se borran tus datos del servidor y se cortan todos tus vínculos. No se puede deshacer. Las alarmas ya guardadas en el celular de un amigo pueden sonar hasta que se conecte.', deleteYes: 'Borrar para siempre', deletePhone: 'Se borra desde la app de tu celular, con huella o PIN.', deleteWait: 'Hace poco se cerró la sesión de tu celular. Por seguridad hay que esperar 24 horas desde entonces.',
    webOnly: 'Esta cuenta solo está en la web: no se te puede despertar.', phoneToo: 'Las alarmas de tus amigos suenan en tu celular.',
  },
  data: {
    title: 'Qué se guarda',
    rows: [
      ['Tu nombre y tus vínculos', 'En el servidor, hasta que borres la cuenta. También los permisos que da cada persona.'],
      ['Tus alarmas', 'En el servidor y en el celular de quien las recibe. El resultado se oculta a las 2 horas y se borra a las 24.'],
      ['Los mensajes', 'El servidor puede leerlos. Los borra cuando el celular los recibe y, como máximo, 24 horas después de la alarma. En el celular se quedan.'],
      ['Las direcciones de internet', 'Solo ocultas y para limitar intentos, como máximo un día.'],
      ['En este navegador', 'Tu sesión, el tema, el reloj, tus grupos y los nombres que pusiste a tus amigos.'],
      ['Lo que no se pide', 'Ni contactos, ni teléfonos, ni ubicación. No hay publicidad ni medición de terceros.'],
    ] as const,
  },
  notFound: { title: 'Esta página no existe', back: 'Ir a Alarmas' },
};

export const EXPECT: { [K in Expectation['kind']]: (o: { range: string; time: string; limit: number }) => string } = {
  rings: ({ range }) => `Dentro de su horario (${range}): sonará sin que tenga que aceptarla.`,
  outside: ({ range }) => `Fuera de su horario (${range}): tendrá que aceptarla.`,
  asks: () => 'Tendrá que aceptarla antes.',
  repeats: () => 'Al repetirse, tendrá que aceptarla. Termina sola a los 30 días.',
  no_permission: () => 'No te ha dado permiso.',
  day_full: ({ limit }) => `Ya tiene ${limit} tuyas el mismo día, que es su límite.`,
  too_many: ({ limit }) => `Ya tiene ${limit} tuyas pendientes, que es el máximo.`,
  too_close: ({ time }) => `Ya tiene una tuya a las ${time}. Deja al menos 10 minutos.`,
  no_text: () => 'No recibe mensajes: le llegará sin texto.',
};

export const REASON: Record<RefusalReason, { now: string; at: string }> = {
  outside_schedule: { now: 'Ahora está fuera de su horario.', at: 'Esa hora está fuera de su horario.' },
  limit_reached: { now: 'Ya usaste los intentos de hoy.', at: 'Llegaste al límite de alarmas para esta persona.' },
  too_soon: { now: 'Espera 5 minutos desde que terminó la anterior.', at: 'Espera unos minutos y vuelve a intentarlo.' },
  too_close: { now: 'Hay otra muy cerca.', at: 'Hay otra tuya a menos de 10 minutos.' },
  in_past: { now: 'Esa hora ya pasó.', at: 'Esa hora ya pasó en su celular.' },
};

const STALE = 'Esto cambió mientras tanto. Ya ves la versión actual.';

/** `when`: from when it can be tried again. `long`: it is the limit of the whole day (D48), not of the last minute. */
export const ERROR: Record<ErrorCode | 'network' | 'unreadable', (when: string, long: boolean) => string> = {
  network: () => 'No se pudo conectar. Revisa tu internet e inténtalo otra vez.',
  unreadable: () => 'El servidor respondió algo que esta página no entiende. Recárgala.',
  bad_request: () => 'Hay un dato que no es válido. Revísalo.',
  wrong_code_kind: () => 'Ese código es de otro tipo. Los de invitación sirven para vincularse y los de sesión para abrir tu cuenta.',
  own_invite: () => 'Esa invitación es tuya. Pásasela a tu amigo.',
  wrong_match: () => T.link.wrong,
  unauthorized: () => 'Tu sesión se cerró.',
  forbidden: () => 'El servidor rechazó la petición. Abre la web desde su dirección normal.',
  signup_closed: () => 'Por ahora no se admiten cuentas nuevas.',
  phone_only: () => 'Esto solo se puede hacer en tu celular.',
  approval_required: () => 'Esto se aprueba en tu celular.',
  approval_invalid: () => 'La aprobación no sirvió. Inténtalo otra vez.',
  not_found: () => 'Eso ya no existe.',
  invalid_code: () => 'Ese código no existe, ya se usó o venció. Pide otro.',
  conflict: () => STALE,
  finished: () => 'Esa alarma ya terminó.',
  already_linked: () => 'Ya están vinculados.',
  unavailable: () => STATE.unavailable,
  outside_schedule: () => 'Una alarma guardada no se puede mover fuera de su horario. Crea otra: tendrá que aceptarla.',
  too_soon: () => REASON.too_soon.now,
  too_close: () => REASON.too_close.at,
  in_past: () => REASON.in_past.at,
  limit_reached: () => 'Llegaste al límite.',
  needs_acceptance: () => T.track.recreate,
  too_large: () => 'Es demasiado largo.',
  rate_limited: (when, long) => (long ? `Se alcanzó el límite diario. Podrás volver a intentarlo ${when}.` : `Demasiadas peticiones seguidas. Vuelve a intentarlo ${when}.`),
  too_many_attempts: (when) => `Demasiados códigos equivocados. Vuelve a intentarlo ${when}.`,
  internal: () => 'El servidor falló. Inténtalo otra vez.',
  try_again: (when) => `El servidor está ocupado. Vuelve a intentarlo ${when}.`,
};
