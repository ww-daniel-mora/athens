import React from 'react';
import { BulletIcon, ArchiveIcon, ArrowLeftOnBoxIcon, CheckboxIcon, UnreadIcon } from "@/Icons/Icons";
import { useToken, Button, Flex, Box, ButtonGroup, HStack, MenuItemGroup, MenuItem, Text, VStack } from "@chakra-ui/react";
import { ContextMenuContext } from "@/App/ContextMenuContext";

export const NotificationItem = (props) => {
  const { notification, children, ...otherProps } = props;
  const { id, isRead, object, notificationTime } = notification;
  const { onOpenItem, onMarkAsRead, onMarkAsUnread, onArchive, onUnarchive, ...boxProps } = otherProps;
  const { addToContextMenu, getIsMenuOpen } = React.useContext(ContextMenuContext);
  const ref = React.useRef(null);
  const isMenuOpen = getIsMenuOpen(ref);
  // v3 has no useTheme() (see Block/Container.tsx for the same pattern) - lineHeights.moderate
  // (1.5) is v3's default-theme equivalent of v2's lineHeights.base (also 1.5, name not carried
  // over - see theme.js's Phase G comments).
  const [fontSizeMd] = useToken("fontSizes", ["md"]);
  const [lineHeightModerate] = useToken("lineHeights", ["moderate"]);
  const indicatorHeight = `calc(${lineHeightModerate} * ${fontSizeMd})`;

  const ContextMenuItems = () => {
    return <MenuItemGroup>
      <MenuItem value="open" onClick={() => onOpenItem(object.parentUid, id)}><ArrowLeftOnBoxIcon />Open {object.name ? "page" : "block"}</MenuItem>
      {isRead
        ? <MenuItem value="mark-unread" onClick={() => onMarkAsUnread(id)}><UnreadIcon />Mark as unread</MenuItem>
        : <MenuItem value="mark-read" onClick={() => onMarkAsRead(id)}><CheckboxIcon />Mark as read</MenuItem>}
      <MenuItem value="archive" onClick={() => onArchive(id)}><ArchiveIcon />Archive</MenuItem>
    </MenuItemGroup>
  }

  return (<VStack
    className="notification"
    overflow="hidden"
    flexShrink={0}
    key={id + notificationTime}
    ref={ref}
    p={2}
    gap={1}
    align="stretch"
    userSelect="none"
    transitionProperty="common"
    transitionDuration="fast"
    transitionTimingFunction="ease-in-out"
    border="1px solid"
    borderColor={"separator.divider"}
    boxShadow={isMenuOpen ? "focusInset" : "none"}
    borderRadius="md"
    bg={isRead ? "transparent" : "interaction.surface"}
    color={isRead ? "foreground.secondary" : "foreground.primary"}
    _hover={{
      cursor: "pointer",
      bg: "interaction.surface.hover"
    }}
    onClick={(e) => { if (e?.button === 0) onOpenItem(object.parentUid, id) }}
    onContextMenu={(e) => {
      addToContextMenu({ event: e, component: ContextMenuItems, ref });
    }}
    {...boxProps}
  >
    <HStack
      alignItems="flex-start"
      textAlign="left"
      gap={1.5}
    >
      <Flex
        width={2}
        flexShrink={0}
        placeItems="center"
        placeContent="center"
        height={indicatorHeight}
      >
        {isRead ? (null) : (
          <BulletIcon
            fontSize="3xl"
            color="info"
          />
        )}
      </Flex>
      <VStack flexShrink={1} gap={0} align="stretch">
        {children}
      </VStack>
    </HStack>
    <HStack justifyContent="space-between" >
      <Text fontSize="sm"
        marginLeft="14px"
        color="gray">{notificationTime}</Text>
      <ButtonGroup
        transitionProperty="common"
        transitionDuration="fast"
        transitionTimingFunction="ease-in-out"
        css={{
          opacity: 0,
          ".notification:hover &": {
            opacity: 1
          }
        }}
        variant="ghost"
        flex="0 0 auto"
        onClick={(e) => e.stopPropagation()}
        size="xs"
        alignSelf="flex-end"
      >
        <Button onClick={() => onArchive(id)}><ArchiveIcon />Archive</Button>
      </ButtonGroup>
    </HStack>
  </VStack>)
}

