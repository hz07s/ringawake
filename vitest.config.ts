import { defineConfig } from 'vitest/config';

export default defineConfig({
  test: {
    include: ['contract/test/**/*.test.ts', 'server/test/**/*.test.ts'],
    /** This computer has little memory and is shared. */
    maxWorkers: 2,
    testTimeout: 20_000,
  },
});
