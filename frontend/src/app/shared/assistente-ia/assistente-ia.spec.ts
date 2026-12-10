import { TestBed } from '@angular/core/testing';
import { vi } from 'vitest';
import { AssistenteIa } from './assistente-ia';

describe('AssistenteIa', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [AssistenteIa],
    }).compileComponents();
  });

  function iniciar() {
    const fixture = TestBed.createComponent(AssistenteIa);
    fixture.detectChanges();
    const raiz = fixture.nativeElement as HTMLElement;
    return { fixture, raiz };
  }

  it.each(['pointerup', 'pointercancel', 'lostpointercapture'])('arrasta sem abrir o chat e encerra em %s', (fim) => {
    const { fixture, raiz } = iniciar();
    const comp = fixture.componentInstance;
    comp.estado.set('greeting');
    fixture.detectChanges();
    const host = raiz.querySelector<HTMLElement>('.ai-assistant')!;
    const mascote = raiz.querySelector<HTMLElement>('.ai-mascot')!;
    host.style.right = '8px';
    host.style.bottom = '24px';
    mascote.setPointerCapture = vi.fn();
    mascote.hasPointerCapture = vi.fn(() => true);
    mascote.releasePointerCapture = vi.fn();
    const ponteiro = (tipo: string, x: number, y: number) => {
      const evento = new Event(tipo, { bubbles: true, cancelable: true });
      Object.assign(evento, { pointerId: 1, isPrimary: true, button: 0, clientX: x, clientY: y });
      mascote.dispatchEvent(evento);
    };
    ponteiro('pointerdown', 500, 500);
    ponteiro('pointermove', 400, 400);
    expect(host.style.right).toBe('108px');
    expect(host.style.bottom).toBe('124px');
    expect(comp.arrastando()).toBe(true);
    ponteiro(fim, 400, 400);
    expect(comp.arrastando()).toBe(false);
    mascote.click();
    expect(comp.estado()).toBe('greeting');
    ponteiro('pointerdown', 400, 400);
    ponteiro('pointerup', 400, 400);
    mascote.click();
    expect(comp.estado()).toBe('chat');
  });

  it('preserva a posição inicial e não interpreta pequenos movimentos como arraste', () => {
    const { fixture, raiz } = iniciar();
    const comp = fixture.componentInstance;
    const host = raiz.querySelector<HTMLElement>('.ai-assistant')!;
    expect(host.style.right).toBe('');
    const alvo = { setPointerCapture: vi.fn(), hasPointerCapture: () => false };
    const evento = { isPrimary: true, button: 0, pointerId: 2, clientX: 50, clientY: 50, currentTarget: alvo } as unknown as PointerEvent;
    comp.iniciarArraste(evento);
    comp.moverArraste({ ...evento, clientX: 52, clientY: 52 } as PointerEvent);
    expect(comp.arrastando()).toBe(false);
    expect(host.style.right).toBe('');
    comp.finalizarArraste(evento);
  });

  it('should create the component', () => {

    const { fixture } = iniciar();
    expect(fixture.componentInstance).toBeTruthy();
  });

  it('should render the assistant root with the greeting and the input', () => {
    const { raiz } = iniciar();

    expect(raiz.querySelector('.ai-assistant')?.getAttribute('data-state')).toBe('hidden');
    expect(raiz.textContent).toContain('Posso te ajudar a reservar uma sala?');
    expect(raiz.querySelector('input.ai-panel__input')).toBeTruthy();
    expect(raiz.querySelector('.ai-panel')).toBeTruthy();
    expect(raiz.querySelector('svg[viewBox="0 0 120 140"]')).toBeTruthy();
  });

  it('should keep the send button disabled while the field is empty', () => {
    const { raiz } = iniciar();
    const botao = raiz.querySelector<HTMLButtonElement>('button.ai-panel__send');

    expect(botao?.disabled).toBe(true);
  });

  it.each([
    ['2026-11-19T12:00:00', '19/11/2026', 13],
    ['2026-11-20T12:00:00', '20/11/2026', 13],
    ['2026-11-21T12:00:00', '23/11/2026', 8],
    ['2026-11-22T12:00:00', '23/11/2026', 8],
    ['2022-12-31T12:00:00', '02/01/2023', 8],
    ['2026-12-09T14:18:00', '09/12/2026', 15],
    ['2026-12-09T21:59:00', '09/12/2026', 22],
    ['2026-12-09T22:00:00', '10/12/2026', 8],
    ['2026-12-09T23:59:00', '10/12/2026', 8],
    ['2026-11-20T23:30:00', '23/11/2026', 8],
  ])('usa data e horário dinâmicos ao abrir a ajuda em %s e copia o exemplo', (agora, esperada, hora) => {

    vi.useFakeTimers({ toFake: ['Date'] });
    try {
      vi.setSystemTime(new Date('2026-10-19T12:00:00'));
      const { fixture, raiz } = iniciar();
      vi.setSystemTime(new Date(agora));

      fixture.componentInstance.estado.set('greeting');
      fixture.componentInstance.tocarNoMascote();
      fixture.detectChanges();

      const exemplos = raiz.querySelectorAll<HTMLButtonElement>('button.ai-chip');
      const texto = `Sala para o dia ${esperada} para cinco pessoas das ${hora}h às ${hora + 1}h`;
      expect(Array.from(exemplos, botao => botao.textContent)).toEqual([
        expect.stringMatching(/^Quero uma sala para 4 pessoas amanhã\(\d{2}\/\d{2}\/\d{4}\) das 14h às 15h$/),

        texto,
        'Quero agendar uma sala',
      ]);
      exemplos[1].click();
      fixture.detectChanges();
      expect(raiz.querySelector<HTMLInputElement>('input.ai-panel__input')?.value).toBe(texto);
    } finally {
      vi.useRealTimers();
    }
  });

  it.each([
    ['2026-12-09', '10/12/2026'],
    ['2026-12-31', '01/01/2027'],
    ['2026-11-20', '21/11/2026'],
  ])('exibe a data de amanhã a partir de %s e copia o primeiro exemplo', (hoje, amanha) => {
    vi.useFakeTimers({ toFake: ['Date'] });
    try {
      vi.setSystemTime(new Date(`${hoje}T14:18:00`));
      const { fixture, raiz } = iniciar();
      fixture.componentInstance.estado.set('greeting');
      fixture.componentInstance.tocarNoMascote();
      fixture.detectChanges();

      const exemplo = raiz.querySelector<HTMLButtonElement>('button.ai-chip')!;
      const texto = `Quero uma sala para 4 pessoas amanhã(${amanha}) das 14h às 15h`;
      expect(exemplo.textContent).toBe(texto);
      exemplo.click();
      fixture.detectChanges();
      expect(raiz.querySelector<HTMLInputElement>('input.ai-panel__input')?.value).toBe(texto);
    } finally {
      vi.useRealTimers();
    }
  });

  it('should enable the send button after typing', () => {

    const { fixture, raiz } = iniciar();
    const campo = raiz.querySelector<HTMLInputElement>('input.ai-panel__input')!;
    campo.value = 'Sala para 4 pessoas';
    campo.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const botao = raiz.querySelector<HTMLButtonElement>('button.ai-panel__send');
    expect(botao?.disabled).toBe(false);
  });

  it('should append the user message and the response with actions to the history', async () => {
    const { fixture, raiz } = iniciar();
    fixture.componentRef.setInput('processarMensagem', async () => ({
      texto: 'Sala Comp 01, amanhã, 14h às 15h',
      acoes: [{ rotulo: 'Reservar', primaria: true, aoClicar: async () => 'Reservado!' }],
    }));

    const campo = raiz.querySelector<HTMLInputElement>('input.ai-panel__input')!;
    campo.value = 'sala para 4 amanhã às 14h';
    campo.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.componentInstance.enviar();
    fixture.detectChanges();

    const mensagens = raiz.querySelectorAll('.ai-msg');
    expect(mensagens.length).toBe(2);
    expect(mensagens[0].textContent).toContain('sala para 4 amanhã às 14h');
    expect(mensagens[0].classList).toContain('ai-msg--usuario');
    expect(mensagens[1].textContent).toContain('Sala Comp 01, amanhã, 14h às 15h');
    expect(mensagens[1].querySelector('button.ai-btn--primary')?.textContent).toContain('Reservar');
  });

  it('should show actions only on the latest message', async () => {
    const { fixture, raiz } = iniciar();
    fixture.componentRef.setInput('processarMensagem', async (texto: string) =>
      texto === 'primeiro'
        ? { texto: 'Primeira resposta', acoes: [{ rotulo: 'Ação antiga', aoClicar: async () => 'ok' }] }
        : { texto: 'Segunda resposta' },
    );

    const campo = raiz.querySelector<HTMLInputElement>('input.ai-panel__input')!;
    campo.value = 'primeiro';
    campo.dispatchEvent(new Event('input'));
    await fixture.componentInstance.enviar();
    fixture.detectChanges();

    expect(raiz.querySelectorAll('.ai-msg')[1].querySelector('.ai-actions')).toBeTruthy();

    campo.value = 'segundo';
    campo.dispatchEvent(new Event('input'));
    await fixture.componentInstance.enviar();
    fixture.detectChanges();

    const mensagens = raiz.querySelectorAll('.ai-msg');
    expect(mensagens.length).toBe(4);
    expect(mensagens[1].querySelector('.ai-actions')).toBeNull();
    expect(mensagens[3].querySelector('.ai-actions')).toBeNull();
    expect(mensagens[3].textContent).toContain('Segunda resposta');
  });

  it('should open the side panel with the controls and the backdrop in the chat state', () => {
    const { fixture, raiz } = iniciar();
    fixture.componentInstance.estado.set('chat');
    fixture.detectChanges();

    expect(raiz.querySelector('.ai-panel')?.classList).toContain('ai-panel--aberto');
    expect(raiz.querySelector('.ai-panel__controles')).toBeTruthy();
    const backdrop = raiz.querySelector<HTMLElement>('.ai-backdrop');
    expect(backdrop?.classList.contains('ai-backdrop--ativo')).toBe(true);
  });

  it('should minimize when the backdrop is clicked and restore from the mascot', () => {
    const { fixture, raiz } = iniciar();
    const comp = fixture.componentInstance;
    comp.estado.set('chat');
    fixture.detectChanges();

    const backdrop = raiz.querySelector<HTMLElement>('.ai-backdrop')!;
    backdrop.click();
    fixture.detectChanges();

    expect(raiz.querySelector('.ai-assistant')?.getAttribute('data-minimized')).toBe('true');
    expect(raiz.querySelector('.ai-panel')?.classList).not.toContain('ai-panel--aberto');
    expect(backdrop.classList.contains('ai-backdrop--ativo')).toBe(false);

    comp.tocarNoMascote();
    fixture.detectChanges();

    expect(raiz.querySelector('.ai-assistant')?.getAttribute('data-minimized')).toBeNull();
    expect(raiz.querySelector('.ai-panel')?.classList).toContain('ai-panel--aberto');
  });

  it('should clear the typed text when the chat is closed', () => {
    const { fixture, raiz } = iniciar();
    const comp = fixture.componentInstance;
    comp.estado.set('chat');
    fixture.detectChanges();

    const campo = raiz.querySelector<HTMLInputElement>('input.ai-panel__input')!;
    campo.value = 'Sala para 4';
    campo.dispatchEvent(new Event('input'));
    fixture.detectChanges();

    const fechar = raiz.querySelector<HTMLButtonElement>('button.ai-panel__ctl--close')!;
    fechar.click();
    fixture.detectChanges();

    expect(comp.texto()).toBe('');
    expect(raiz.querySelector('.ai-assistant')?.getAttribute('data-minimized')).toBe('true');
  });

  it('should flag an unread reply while minimized and clear it on restore', async () => {
    const { fixture, raiz } = iniciar();
    const comp = fixture.componentInstance;
    comp.estado.set('chat');
    fixture.componentRef.setInput('processarMensagem', async () => 'Reserva feita!');
    fixture.detectChanges();

    // minimiza e uma resposta chega no meio da conversa
    comp.minimizar();
    fixture.detectChanges();

    const campo = raiz.querySelector<HTMLInputElement>('input.ai-panel__input')!;
    campo.value = 'sala amanhã 14h';
    campo.dispatchEvent(new Event('input'));
    await comp.enviar();
    fixture.detectChanges();

    expect(raiz.querySelector('.ai-mascot__badge')).toBeTruthy();

    comp.restaurar();
    fixture.detectChanges();
    expect(raiz.querySelector('.ai-mascot__badge')).toBeNull();
    expect(raiz.querySelector('.ai-panel__msgs')?.textContent).toContain('Reserva feita!');
  });
});
