// The packages LNReader plugins require(), as LNReader's app provides them, in one script
// for Sylph's QuickJS host (source/lnreader). Plugins expect dayjs with these extensions
// already loaded: they call .format("LL") and parse dates without extending it themselves.
// Web APIs QuickJS lacks, which plugins use: URL (129 of 393), URLSearchParams, atob / btoa.
import 'core-js/actual/url';
import 'core-js/actual/url-search-params';
import 'core-js/actual/atob';
import 'core-js/actual/btoa';
import { load } from 'cheerio';
import { Parser } from 'htmlparser2';
import dayjs from 'dayjs';
import customParseFormat from 'dayjs/plugin/customParseFormat';
import localizedFormat from 'dayjs/plugin/localizedFormat';
import relativeTime from 'dayjs/plugin/relativeTime';
import { gcm } from '@noble/ciphers/aes.js';
import { bytesToUtf8, utf8ToBytes } from '@noble/ciphers/utils.js';

dayjs.extend(customParseFormat);
dayjs.extend(localizedFormat);
dayjs.extend(relativeTime);

globalThis.__sylphLibs = {
  cheerio: { load },
  htmlparser2: { Parser },
  dayjs,
  aes: { gcm },
  utils: { utf8ToBytes, bytesToUtf8 },
};
