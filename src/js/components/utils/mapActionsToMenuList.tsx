import {
  Menu,
  MenuItem,
  MenuItemProps,
  MenuItemGroupProps,
} from "@chakra-ui/react";
import React from "react";
import { SimpleTooltip } from "./SimpleTooltip";


type ActionsListMenuItem = MenuItemProps & {
  type: "action";
  title: React.ReactNode;
  tooltip?: React.ReactNode;
  tooltipProps?: any;
  fn: (any) => void;
}

type ActionsListDivider = {
  type: "divider";
}

type ActionsListGroup = MenuItemGroupProps & {
  type: 'group';
  title?: React.ReactNode;
  items: Exclude<ActionsListItem, ActionsListGroup>[];
}

export type ActionsListItem = ActionsListMenuItem | ActionsListDivider | ActionsListGroup;

interface mapActionsToMenuListProps {
  target: any;
  menuItems?: ActionsListItem[];
}

/**
 * mapActionsToMenuList
 * @param target The target object to pass into the functions
 * @param actions The actions to map to menu items
 * @returns an array of items which can be rendered inside a Menu.Content
 */
export const mapActionsToMenuList = ({ target, menuItems }: mapActionsToMenuListProps): React.ReactChild[] => {
  if (!target) console.error("mapActionsToMenuList: target is undefined");
  if (!menuItems) return null;

  return menuItems.map((menuItem, index) => {
    const { type } = menuItem;

    if (type === "divider") {
      return <Menu.Separator key={"divider-" + index} />;

    } else if (type === "group") {
      const { items, title, type: _type, ...groupProps } = menuItem as ActionsListGroup;
      return (
        <Menu.ItemGroup {...groupProps} key={"group-" + index}>
          {title && <Menu.ItemGroupLabel>{title}</Menu.ItemGroupLabel>}
          {mapActionsToMenuList({ target, menuItems: items })}
        </Menu.ItemGroup>
      );

    } else if (type === "action") {
      const { title, tooltip, tooltipProps, fn, onClick, type: _type, ...menuItemProps } = menuItem as ActionsListMenuItem & { onClick?: MenuItemProps["onClick"] };
      const niceProps = menuItemProps as MenuItemProps;
      // `fn` is this API's own click handler (called with `target`); an explicit
      // `onClick` passed through MenuItemProps still wins if both are given.
      const handleClick = onClick ?? (fn ? () => fn(target) : undefined);

      if (tooltip) {
        return (
          <SimpleTooltip
            key={"item-" + index}
            {...tooltipProps}
            label={tooltip}
            hasArrow
            placement="right"
          >
            <MenuItem value={String(index)} onClick={handleClick} {...niceProps}>{title}</MenuItem>
          </SimpleTooltip>
        );
      } else {
        return <MenuItem key={"item-" + index} value={String(index)} onClick={handleClick} {...niceProps}>{title}</MenuItem>
      }
    } else {
      return null;
    }
  });
};
