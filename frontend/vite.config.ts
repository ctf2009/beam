import { defineConfig } from 'vite';

// Keep the pre-upgrade browser baseline explicit when changing bundlers.
export default defineConfig({
  build: { target: ['chrome107', 'edge107', 'firefox104', 'safari16'] },
});
