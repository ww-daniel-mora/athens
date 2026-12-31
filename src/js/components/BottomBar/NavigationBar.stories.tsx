import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { NavigationBar, NavigationBarProps } from './NavigationBar';

const meta = preview.meta({
  component: NavigationBar,
  // The rule reads the label and the number on it as one word, "Notifications3".
  parameters: { a11y: { config: { rules: [{ id: 'label-content-name-mismatch', enabled: false }] } } },
});

const noop = () => { };

const actions = { onToday: noop, onSearch: noop, onNotifications: noop, onMenu: noop, onDictate: noop };

const bar = (props: Partial<NavigationBarProps>) => (
  <NavigationBar graph={{ name: 'Elm Street Garden', color: 'green' }} {...actions} {...props} />
);

export const Default = meta.story({ render: () => bar({}) });

export const Today = meta.story({ render: () => bar({ isToday: true, notificationsName: 'Notifications, 3 unread', unreadLabel: '3' }) });

export const ManyUnread = meta.story({ render: () => bar({ notificationsName: 'Notifications, 140 unread', unreadLabel: '99+' }) });

export const WithDictation = meta.story({
  globals: { viewport: { value: 'mobile1' } },
  render: () => bar({ dictation: 'none', unreadLabel: '3', notificationsName: 'Notifications, 3 unread' }),
});

export const WhileDictating = meta.story({ render: () => bar({ isToday: true, dictation: 'listening' }) });

export const WhileAsking = meta.story({ render: () => bar({ dictation: 'asking' }) });

export const WhileWriting = meta.story({ render: () => bar({ dictation: 'writing' }) });

export const NotificationsOff = meta.story({ render: () => bar({ onNotifications: null }) });

export const WithItsMenuOpen = meta.story({
  globals: { viewport: { value: 'mobile1' } },
  render: () => bar({ sheet: 'menu', dictation: 'none', unreadLabel: '3', notificationsName: 'Notifications, 3 unread' }),
});

export const NoGraphYet = meta.story({ render: () => bar({ graph: null }) });
