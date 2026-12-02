import { defineConfig } from 'vite';
import react from '@vitejs/plugin-react';

// Built into PUBLIC on the class path, where OfficeFloor's web server serves it.
// "npm run dev" serves it from Vite, sending /api to OfficeFloor on port 7878.
export default defineConfig({
  plugins: [react()],
  build: {
    outDir: '../target/classes/PUBLIC',
    emptyOutDir: true
  },
  server: {
    proxy: {
      '/api': 'http://localhost:7878'
    }
  }
});
