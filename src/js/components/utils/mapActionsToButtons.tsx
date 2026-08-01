import {
  Menu,
  IconButton,
  Button,
  Portal
} from "@chakra-ui/react";
import { EllipsisHorizontalIcon } from "@/Icons/Icons";
import { mapActionsToMenuList } from './mapActionsToMenuList';

const mapItemToButton = (action) => {
  const { label, fn, icon, leftIcon, rightIcon } = action;
  return <Button
    key={label}
    onClick={fn}
  >{leftIcon || icon}{action.label}{rightIcon}</Button>
}

export const mapActionsToButtons = (actions, limitShown: number) => {
  const showableActions = actions.slice(0, limitShown);
  const overflowActions = actions.slice(limitShown);

  return <>
    {showableActions.map(action => mapItemToButton(action))}

    {!!overflowActions.length &&
      <Menu.Root size="sm">
        <Menu.Trigger asChild>
          <IconButton variant="ghost" aria-label="Menu">
            <EllipsisHorizontalIcon />
          </IconButton>
        </Menu.Trigger>
        <Portal>
          <Menu.Positioner>
            <Menu.Content>
              {mapActionsToMenuList({ target: null, menuItems: overflowActions })}
            </Menu.Content>
          </Menu.Positioner>
        </Portal>
      </Menu.Root>}
  </>;
};
