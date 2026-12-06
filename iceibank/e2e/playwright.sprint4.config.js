const { defineConfig } = require('@playwright/test');

module.exports = defineConfig({
  testDir: '.',
  testMatch: 'sprint4.spec.js',
  workers: 1,
  timeout: 25 * 60 * 1000,
  outputDir: 'resultados-sprint4',
  reporter: [['list']],
  use: {
    locale: 'pt-BR',
    launchOptions: { slowMo: 150 },
  },
  webServer: [
    {
      command: 'node apoio/servidor-frontend.js',
      url: 'http://localhost:5500',
      reuseExistingServer: true,
    },
    {
      command: 'node apoio/servidor-estatico.js apoio 5700',
      url: 'http://localhost:5700/painel-sprint4.html',
      reuseExistingServer: true,
    },
  ],
});
