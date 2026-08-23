import * as React from "react";
import {
  Button,
  Menu,
  MenuRadioItemGroup,
  MenuRadioItem,
  Portal,
  VStack,
  Text
} from "@chakra-ui/react";
import { ChevronDownIcon, CheckmarkIcon } from '@/Icons/Icons';

export const Controls = (props) => {
  const { isCheckedFn, properties, hiddenProperties, onChange, menuOptionGroupValue } = props
  return (
    <Menu.Root closeOnSelect={false} size="sm">
      <Menu.Trigger asChild><Button size="sm">Hidden Properties <ChevronDownIcon /></Button></Menu.Trigger>
      <Menu.Positioner><Menu.Content>
        <>
          {properties.map((property) => {
            const isActive = hiddenProperties[property]
            return <Menu.CheckboxItem
              key={property}
              value={property}
              checked={isActive}
              onClick={() => onChange(property)}>
              <Menu.ItemIndicator><CheckmarkIcon /></Menu.ItemIndicator>
              {property}
            </Menu.CheckboxItem>
          })}
        </>
      </Menu.Content></Menu.Positioner>
    </Menu.Root>
  );
}


export const QueryRadioMenu = (props) => {
  const { heading, options, onChange, value } = props
  return (
    <Menu.Root closeOnSelect={false} size="sm">
      <Menu.Trigger asChild>
        <Button
          height="auto"
          display="grid"
          gridTemplateAreas="'main icon'"
          py={1}
          gap={2}
          css={{
            // Two bugs compounded here: missing `&` (see
            // AllPagesTable.tsx's columnWidthCss for the mechanism) *and*
            // a missing `.` before chakra-button__icon, which without it
            // was parsed as a (nonexistent) tag-name selector rather than
            // a class selector.
            "& > span, & .chakra-button__icon": {
              display: "contents"
            },
          }}
        >
          <VStack
            align="stretch"
            gap={0}
            textAlign="start"
            gridArea="main"
          >
            <Text>{heading}</Text>
            {/* A genuinely empty child collapses this line's height instead
                of reserving it (confirmed live: Board's Group By button,
                whose value defaults to unset, renders one line shorter
                than its siblings in the same ButtonGroup). A non-breaking
                space keeps every button in the row the same height
                regardless of whether a value is picked yet, without
                putting judgment-call placeholder wording ("None"?
                "Not set"?) in a component several different headings
                share. */}
            <Text fontWeight="normal" color="foreground.secondary">{value || ' '}</Text>
          </VStack>
          <ChevronDownIcon gridArea="icon" />
        </Button>
      </Menu.Trigger>
      {/* Un-portaled, this menu rendered in normal document flow - confirmed
          live it could get stacked behind other content in the same query
          block (e.g. QueryTableV2's own sticky, z-indexed column headers,
          header-row-cell-style in table.cljs), silently blocking clicks on
          menu items underneath. Portal (the same fix Autocomplete.tsx's
          popover already uses) renders it at the document root instead. */}
      <Portal>
        <Menu.Positioner>
          <Menu.Content>
            <MenuRadioItemGroup value={value} onValueChange={(details) => onChange(details.value)}>
              {options.map(x =>
                <MenuRadioItem key={x} value={x}>
                  {x}
                </MenuRadioItem>
              )}
            </MenuRadioItemGroup>
          </Menu.Content>
        </Menu.Positioner>
      </Portal>
    </Menu.Root>
  );
}
