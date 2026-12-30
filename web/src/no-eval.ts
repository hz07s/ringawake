import { z } from 'zod';

// The policy of the page forbids code made from text, which the schemas would use to go faster. It has to be said before the
// contract creates them, so this file is the first import.
z.config({ jitless: true });
