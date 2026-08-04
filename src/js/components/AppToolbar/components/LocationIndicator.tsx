import { ChevronDownIcon } from '@/Icons/Icons';
import type React from 'react';
import { ActionsListItem, mapActionsToMenuList } from '@/utils/mapActionsToMenuList';
import { Heading, VStack, Menu, Portal, Button } from '@chakra-ui/react';

interface LocationIndicatorProps {
  currentLocationName: string;
  isVisible: boolean;
  breadcrumbs?: {}[],
  actions?: ActionsListItem[],
  uid?: string
}

export const LocationIndicator = (props: LocationIndicatorProps) => {
  const { isVisible,
    currentLocationName,
    breadcrumbs,
    actions,
    uid
  } = props;

  return <VStack
    opacity={isVisible ? 1 : 0}
    transform={isVisible ? 'translateY(0)' : 'translateY(25%)'}
    transition="transform 0.2s ease-in-out, opacity 0.2s ease-in-out"
    gap={-0.25} align="flex-start" flex={1}
    maxWidth="50%"
    tabIndex={isVisible ? 0 : -1}
    pointerEvents={isVisible ? 'all' : 'none'}
  >
    {/* TODO(Phase G follow-up): Menu/MenuButton/MenuList are v2's flat Menu API - this branch
        is currently unreachable (no caller passes `actions`), same deferred v3 Menu.Root/
        Positioner/Content compound-API rewrite as ContextMenuContext.tsx applies here if/when
        it's wired up. */}
    {(actions) ? (
      <Menu.Root lazyMount positioning={{ placement: "bottom" }}>
        <Menu.Trigger asChild>
        <Button
          variant="ghost"
          fontSize="sm"
          size="sm"
          overflow="hidden"
          textAlign="start"
          css={{
            // Both keys were missing `&` (see AllPagesTable.tsx's
            // columnWidthCss for the mechanism).
            "& > span": {
              whiteSpace: "nowrap",
              overflow: "hidden",
              textOverflow: "ellipsis",
              alignItems: "flex-start",
              justifyContent: "flex-start"
            },
            ...(breadcrumbs && {
              "& .chakra-button__icon": {
                alignSelf: "flex-end"
              }
            })
          }}
          {...(breadcrumbs && {
            height: "auto",
            py: 1,
            px: 2
          })}
          >
          {breadcrumbs && <Heading lineClamp={1} maxWidth="100%" display="block" textTransform="uppercase" textAlign="start" color="foreground.secondary" fontSize="50%">{(breadcrumbs[0] as {label?: React.ReactNode}).label}</Heading>}
          {currentLocationName}
          <ChevronDownIcon color="foreground.secondary" />
        </Button>
        </Menu.Trigger>
        <Portal>
          <Menu.Positioner><Menu.Content>
            {mapActionsToMenuList({ target: uid, menuItems: actions })}
          </Menu.Content></Menu.Positioner>
        </Portal>
      </Menu.Root>
    ) : (
      <Heading pl={2} whiteSpace="nowrap" lineClamp={1} color="foreground.secondary" size="xs">{currentLocationName}</Heading>
    )}
  </VStack>
}
