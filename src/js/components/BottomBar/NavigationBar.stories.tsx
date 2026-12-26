import * as React from 'react';
import { ChakraProvider } from '@chakra-ui/react';
import { theme } from '../../theme/theme';
import { NavigationBar, NavigationBarProps } from './NavigationBar';

const noop = () => { };

const actions = { onToday: noop, onSearch: noop, onNotifications: noop, onMenu: noop };

const bar = (props: Partial<NavigationBarProps>) => (
  <ChakraProvider value={theme}>
    <NavigationBar {...actions} {...props} />
  </ChakraProvider>
);

export const Default = () => bar({});

export const Today = () => bar({ isToday: true, notificationsName: 'Notifications, 3 unread', unreadLabel: '3' });

export const ManyUnread = () => bar({ notificationsName: 'Notifications, 140 unread', unreadLabel: '99+' });

export const NotificationsOff = () => bar({ onNotifications: null });
