import { defineConfig } from 'vite';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

// Mirrors babel.config.js's module-resolver alias ("@" -> src/js/components)
// so the same import paths the real app build uses (e.g. "@/Icons/Icons")
// resolve under Ladle's Vite dev server too.
export default defineConfig({
  resolve: {
    alias: {
      '@': path.resolve(__dirname, 'src/js/components'),
    },
  },
});
