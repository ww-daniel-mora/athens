import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';
import starlightLinksValidator from 'starlight-links-validator';

const site = 'https://ww-daniel-mora.github.io';
const repository = 'https://github.com/ww-daniel-mora/athens';

export default defineConfig({
  site,
  base: '/athens',
  // The docs workflow puts the pages of other tools beside this: /library, /storybook and /api.html.
  outDir: '../target/site',
  integrations: [
    starlight({
      title: 'Athens',
      favicon: '/favicon.svg',
      customCss: ['./src/styles/athens.css'],
      social: [{ icon: 'github', label: 'GitHub', href: repository }],
      editLink: { baseUrl: `${repository}/edit/main/website/` },
      plugins: [starlightLinksValidator({ exclude: ['/athens/library/', '/athens/storybook/', '/athens/api.html'] })],
      sidebar: [
        { label: 'Overview', slug: 'index' },
        { label: 'Get started', items: ['get-started/tour', 'get-started/kubernetes'] },
        {
          label: 'Integration',
          items: [
            {
              label: 'Language model',
              items: [
                'integration/language-model/introduction',
                'integration/language-model/anthropic',
                'integration/language-model/google',
                'integration/language-model/openai',
                'integration/language-model/openrouter',
                'integration/language-model/ollama',
                'integration/language-model/helm-chart',
                'integration/language-model/other',
              ],
            },
            {
              label: 'Dictation',
              items: [
                'integration/speech/introduction',
                'integration/speech/whisper-cpp',
                'integration/speech/whisper-cpp-nvidia',
                'integration/speech/groq',
                'integration/speech/openai',
                'integration/speech/other',
              ],
            },
          ],
        },
        { label: 'Themes', items: ['themes/build-a-theme', 'themes/properties'] },
        { label: 'Configuration', items: ['configuration/server', 'configuration/single-sign-on', 'configuration/directory', 'configuration/ldap', 'configuration/encryption', 'configuration/dictation'] },
        {
          label: 'Reference',
          items: [
            'reference/dictation-troubleshooting',
            { label: 'HTTP API', link: `${site}/athens/api.html` },
            { label: 'Helm chart', link: `${repository}/blob/main/helm/athens/README.md` },
            { label: 'Libraries', link: `${site}/athens/library/` },
            { label: 'Components', link: `${site}/athens/storybook/` },
          ],
        },
      ],
    }),
  ],
});
