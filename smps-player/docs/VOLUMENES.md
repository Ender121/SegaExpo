# Volúmenes en los drivers SMPS

Extraído de los desensamblados que usa la herramienta:
`skdisasm/Sound/Z80 Sound Driver.asm` (S3K), `s2disasm/s2.sounddriver.asm` (S2)
y de `src/smps.c` (mi motor). Todo lo de S3K está verificado leyendo el código.

## 1. FM (YM2612): el volumen es una atenuación

- `Volume` de pista: 0 = máximo, 0x7F = silencio (se SUMA al TL).
- El volumen solo afecta a los operadores **portadores** (carriers). En S3K la
  voz marca cuáles con el bit 7 del byte TL (macro `smpsVcTotalLevel`):
  máscara por algoritmo: op1 siempre 0x80 (en el orden del byte), op2 `alg>=5`,
  op3 `alg>=4`, op4 `alg==7` (los demás bits de la tabla se corresponden con
  la tabla `CARR` de mi motor: `{8,8,8,8,C,E,E,F}`).
- `zSendTL` recorre los registros 40h,48h,44h,4Ch (op1,op3,op2,op4) y escribe
  `TL + Volume` solo si el operador es portador.
- Desbordamiento: con `fix_sndbugs` el resultado se satura a 0x7F; sin él
  hace `and 7Fh` (da la vuelta y suena MÁS fuerte: bug original).

## 2. Comandos de volumen

| Flag | Driver | Efecto |
|---|---|---|
| E6 (S1/S2 Z80) | `cfChangeFMVolume` | FM: `Volume += n` (con signo, +=más bajo), reenvía TL. Sin saturar en S2. |
| E4 (S3K) `cfSetVolume` | S3K | FM: `Volume = (n xor 7F) and 7F`, absoluto. PSG: `((n>>3) xor 0F) and 0F`. |
| E5 (S3K) `cfChangeVolume2` | S3K | Ignora el 1.er byte, usa el 2.º como E6. |
| E6 (S3K) `cfChangeVolume` | S3K | Solo FM; suma con signo y satura: <0 → 0 (máx.), >127 → 7F. |
| EC `cfChangePSGVolume` | todos | PSG: `Volume += n`; si ≥ 0F → 0F (silencio); apaga el flag de descanso y retrocede el índice de envolvente. |
| 68k E5/E6 | S1/S2 68k | FM: sumar con signo. EC: PSG sumar. |

Atención: la **numeración de flags de S3K es distinta** de S1/S2 (E5/E6 son
volumen, E9 = spindash, EA = muestra DAC, EB = salto condicional...). Los
`.asm` de S3K se importan por macros, así que no afecta; pero un binario Z80
de S3K no se interpreta con la tabla de S2.

## 3. PSG

- Atenuación 0 (fuerte)..0F (silencio), 4 bits.
- Salida = `Volume + valor de envolvente`; si el resultado ≥ 0x10 → 0F.
  Se combina con los bits de canal y el latch `+10h`; canal de ruido `+20h`.
- Envolventes (`zDoVolEnv`): bytes = atenuación sumada. Comandos: `80` reiniciar
  índice, `81` pone flag de descanso (mantiene sin silenciar), `83` descanso
  total (key off); cualquier otro ≥80 lee el siguiente byte como nuevo índice.

## 4. Volumen inicial

Cabecera de pista: byte `vol` (FM: atenuación TL; PSG: atenuación 0..F).
Los tracks FM aplican `vol` al cambiar de voz (`zSetVoice` reenvía TL).

## 5. DAC

Sin volumen por pista: el nivel es el de la propia muestra (en la composición
se escala con `DAC_SHIFT` en el mix de PicoDrive; ver README).

## 6. Diferencias con `src/smps.c`

| Aspecto | Motor | Driver |
|---|---|---|
| TL portadores | `clamp(tl+vol,0,127)` | S3K satura (fix_sndbugs); S2 original envuelve |
| FM E5/E6 (68k) | suma saturada 0..127 | suma con signo |
| EC PSG | satura 0..15 | satura a 0F (silencio) pero no baja de 0 |
| Z80 E6 en PSG | suma en `vol` (estilo S2) | S3K lo ignora; S2 lo permite |
| E4 absoluto (S3K) | **no implementado** (sin efecto) | fija el volumen absoluto |
| Envolvente PSG Z80 | `(vol+ev)&255`, ≥16 → 15 | igual |
