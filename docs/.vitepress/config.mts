import { defineConfig } from 'vitepress'

export default defineConfig({
  title: 'SignalR Klient',
  description: 'ASP.NET Core SignalR for Kotlin Multiplatform',
  themeConfig: {
    search: { provider: 'local' },
    nav: [
      { text: 'Guide', link: '/getting-started' },
      { text: 'API Reference', link: 'https://signalr-klient.alimmz.dev/api/' },
      { text: 'Versions', link: '/versions' },
      { text: 'Maven Central', link: 'https://central.sonatype.com/artifact/dev.alimmz/signalr-klient/1.0.0-RC1' },
      { text: 'Releases', link: 'https://github.com/Alimmzdev/SignalR-Klient/releases' },
    ],
    sidebar: [
      {
        text: 'Guide',
        items: [
          { text: 'Getting Started', link: '/getting-started' },
          { text: 'Migrate to RC1', link: '/migration' },
          { text: 'Platform Setup', link: '/platform-setup' },
          { text: 'Versions & upgrades', link: '/versions' },
          { text: 'Transports & redirects', link: '/transports' },
          { text: 'Metrics and performance', link: '/performance' },
          { text: 'Custom protocols and transports', link: '/extensions' },
          { text: 'MessagePack', link: '/messagepack' },
          { text: 'Client results', link: '/client-results' },
          { text: 'Streaming', link: '/streaming' },
        ],
      },
    ],
    socialLinks: [{ icon: 'github', link: 'https://github.com/Alimmzdev/SignalR-Klient' }],
    editLink: {
      pattern: 'https://github.com/Alimmzdev/SignalR-Klient/edit/main/docs/:path',
    },
  },
})
