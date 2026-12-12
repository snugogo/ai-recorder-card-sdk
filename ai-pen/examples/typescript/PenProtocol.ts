/**
 * AI PEN (CW-P08) sample-edition helpers: control frames, CRC16, password
 * de-obfuscation, and file-list parsing.
 *
 * Does not talk to Bluetooth or Wi-Fi. Refuses to build frames for delete,
 * wipe, format, reset, power-off, OTA, 0x14 and 0xA3.
 *
 * Behaviour matches units tested on 2026-10-18 and 2026-11-09 (firmware 1.2.0)
 * and official-app checks on 2026-11-28 / 11-29 (firmware 1.2.6).
 * SSID, passwords and FTP parameters must be read from the device at runtime
 * and must not be hard-coded or logged.
 */

const uuid = (x: string) => `0000${x}-0000-1000-8000-00805f9b34fb`;

export const SVC_CTL = uuid('fff0');
export const CH_CTL_W = uuid('fff1');
export const CH_CTL_N = uuid('fff2');
export const SVC_DATA = uuid('ffe0');
export const CH_DATA_W = uuid('ffe1');
export const CH_DATA_N = uuid('ffe2');

export const C = {
  BAT: 0x01,
  FTP_ADDR: 0x03,
  FTP_PORT: 0x04,
  FTP_USER: 0x05,
  FTP_PASS: 0x06,
  REC_STATE: 0x07,
  FW: 0x09,
  WIFI_SSID: 0x0b,
  WIFI_PASS: 0x0c,
  LIST: 0x13,
  DEV_ID: 0x14,
  GET: 0x84,
  WIFI: 0x87,
  TIME: 0x91,
  RESUME: 0xa3,
} as const;

export const GET_START = 0;
export const GET_CANCEL = 1;
export const MARK_BYTES = 512;
export const DATA_PAYLOAD_BYTES = 480;

/** Commands the sample must never send. */
export const FORBIDDEN = [0x14, 0x85, 0x86, 0x88, 0x89, 0x90, 0x92, 0x9a, 0xab, 0xa3];

export const isPenName = (n?: string | null) => {
  const s = String(n || '').toUpperCase();
  return s.includes('AI PEN') || s.includes('AI-RTCAPEN') || s.includes('CW-P08');
};

/** Official model label for UI. Never returns the raw advertisement or a suffix. */
export const displayPenName = (n?: string | null) => (isPenName(n) ? 'CW-P08' : '(device)');

const T = [
  0x0000, 0xcc01, 0xd801, 0x1400, 0xf001, 0x3c00, 0x2800, 0xe401,
  0xa001, 0x6c00, 0x7800, 0xb401, 0x5000, 0x9c01, 0x8801, 0x4400,
];

/** CRC-16/MODBUS (init 0xFFFF), nibble table as used by the device. */
export function crc16(b: Uint8Array, off = 0, len = b.length - off): number {
  let c = 0xffff;
  for (let i = off; i < off + len; i++) {
    const d = b[i];
    c = T[(d ^ c) & 15] ^ (c >> 4);
    c = T[((d >> 4) ^ c) & 15] ^ (c >> 4);
  }
  return c & 0xffff;
}

/** Control frame: 5A LEN CMD params CRC(LE). CRC covers LEN through params. */
export function frame(cmd: number, params: ArrayLike<number> = []): Uint8Array {
  if (FORBIDDEN.includes(cmd)) {
    throw new Error(`sample edition must not send command 0x${cmd.toString(16)}`);
  }
  const f = new Uint8Array(params.length + 5);
  f[0] = 0x5a;
  f[1] = params.length + 3;
  f[2] = cmd;
  for (let i = 0; i < params.length; i++) f[3 + i] = (params as ArrayLike<number>)[i] as number;
  const c = crc16(f, 1, params.length + 2);
  f[f.length - 2] = c & 0xff;
  f[f.length - 1] = c >> 8;
  return f;
}

const bcd = (n: number) => ((Math.floor(n / 10) % 10) << 4) | (n % 10);
const ascii = (s: string) => Array.from(s, (ch) => ch.charCodeAt(0) & 0x7f);
const be24 = (v: number) => [(v >> 16) & 0xff, (v >> 8) & 0xff, v & 0xff];
const rd24 = (b: Uint8Array, o: number) => (b[o] << 16) | (b[o + 1] << 8) | b[o + 2];
const rd32 = (b: Uint8Array, o: number) =>
  ((b[o] << 24) | (b[o + 1] << 16) | (b[o + 2] << 8) | b[o + 3]) >>> 0;

export const timeParams = (d = new Date()) => [
  bcd(Math.floor(d.getFullYear() / 100)),
  bcd(d.getFullYear() % 100),
  bcd(d.getMonth() + 1),
  bcd(d.getDate()),
  bcd(d.getHours()),
  bcd(d.getMinutes()),
  bcd(d.getSeconds()),
];

export const getParams = (name: string, startPacket: number, op = GET_START) => [
  ...ascii(name),
  ...be24(startPacket),
  op,
];

/** The public sample does not send 0xA3; frame(C.RESUME, ...) throws. */
export const resumeParams = (startPacket: number) => be24(startPacket);

export type Msg =
  | { k: 'ctl'; cmd: number; body: Uint8Array; crcOk: boolean }
  | { k: 'list'; first: boolean; last: boolean; count: number; body: Uint8Array }
  | { k: 'data'; idx: number; data: Uint8Array; crcOk: boolean };

/**
 * One BLE notification. Data packets start with FF FF FF; list packets with FF
 * and a 16-bit length; control frames with 5A. The declared control length is
 * ignored: use the notification boundary.
 */
export function parse(b: Uint8Array): Msg | null {
  if (b.length >= 8 && b[0] === 0xff && b[1] === 0xff && b[2] === 0xff) {
    const crcOk = crc16(b, 0, b.length - 2) === (b[b.length - 2] | (b[b.length - 1] << 8));
    return { k: 'data', idx: rd24(b, 3), data: b.subarray(6, b.length - 2), crcOk };
  }
  if (b.length >= 6 && b[0] === 0xff) {
    const t = b[3];
    // Bytes 1-2 are the length of the whole reply (type + count + rows + CRC) and repeat in every
    // packet. Only the reply's last packet ends in the 2-byte CRC; earlier packets stop mid-row and
    // must be kept whole. Join the bodies in order before parseEntries (firmware 1.2.6, 2026-12-11).
    const total = (b[1] << 8) | b[2];
    if (t === C.LIST) {
      const whole = total > 0 && b.length - 3 >= total;
      // An empty list is FF 00 04 13 00 + CRC: LL = 4 leaves no room for a 2-byte count,
      // so byte 5 is CRC, not count (firmware 1.2.6, seen 2026-12-12).
      const count = whole && total < 5 ? 0 : (b[4] << 8) | b[5];
      return { k: 'list', first: true, last: whole, count, body: b.subarray(6, whole ? b.length - 2 : b.length) };
    }
    if (t === 0x1d) return { k: 'list', first: false, last: false, count: -1, body: b.subarray(4) };
    if (t === 0x2d) return { k: 'list', first: false, last: true, count: -1, body: b.subarray(4, b.length - 2) };
    return null;
  }
  if (b.length >= 5 && b[0] === 0x5a) {
    const crcOk = crc16(b, 1, b.length - 3) === (b[b.length - 2] | (b[b.length - 1] << 8));
    return { k: 'ctl', cmd: b[2], body: b.subarray(3, b.length - 2), crcOk };
  }
  return null;
}

export interface PenFile {
  name: string;
  format: number;
  time: number;
  size: number;
  durationSec: number;
}

/** namelen, name, fmt, reserved, time 4B BE, size 4B BE, duration 4B BE, crc 2B. */
export function parseEntries(b: Uint8Array, max = 10000): { files: PenFile[]; used: number } {
  const files: PenFile[] = [];
  let o = 0;
  while (files.length < max && o < b.length) {
    const n = b[o];
    if (!n || o + 1 + n + 16 > b.length) break;
    const name = String.fromCharCode(...b.subarray(o + 1, o + 1 + n)).replace(/\0/g, '');
    const p = o + 1 + n;
    files.push({
      name,
      format: b[p],
      time: rd32(b, p + 2),
      size: rd32(b, p + 6),
      durationSec: rd32(b, p + 10),
    });
    o = p + 16;
  }
  return { files, used: o };
}

/** Tested 0x84 reply: exists, name, packets 3B BE, op. No extra error-code byte. */
export function parseGetReply(body: Uint8Array): { exists: boolean; packets: number; op: number } {
  if (body.length < 5) return { exists: false, packets: 0, op: 0xff };
  return { exists: body[0] === 1, packets: rd24(body, body.length - 4), op: body[body.length - 1] };
}

export const text = (b: Uint8Array) => String.fromCharCode(...b).replace(/\0/g, '').trim();

/** Passwords (0x06 FTP, 0x0c SoftAP) are XOR-ed with 0xFF per byte. Not AES. */
export const unxor = (b: Uint8Array) =>
  String.fromCharCode(...Array.from(b, (x) => x ^ 0xff)).replace(/\0/g, '');

/** "120" → "1.2.0". */
export const fwVersion = (s: string) => (/^\d{3}$/.test(s) ? s.split('').join('.') : s);
