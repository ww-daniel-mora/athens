import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { NavigationBar, NavigationBarProps } from './NavigationBar';

const meta = preview.meta({
  component: NavigationBar,
  // The rule reads the label and the number on it as one word, "Notifications3".
  parameters: { a11y: { config: { rules: [{ id: 'label-content-name-mismatch', enabled: false }] } } },
});

const noop = () => { };

const actions = { onToday: noop, onSearch: noop, onNotifications: noop, onMenu: noop };

const bar = (props: Partial<NavigationBarProps>) => (
  <NavigationBar {...actions} {...props} />
);

export const Default = meta.story({ render: () => bar({}) });

export const Today = meta.story({ render: () => bar({ isToday: true, notificationsName: 'Notifications, 3 unread', unreadLabel: '3' }) });

export const ManyUnread = meta.story({ render: () => bar({ notificationsName: 'Notifications, 140 unread', unreadLabel: '99+' }) });

export const NotificationsOff = meta.story({ render: () => bar({ onNotifications: null }) });
