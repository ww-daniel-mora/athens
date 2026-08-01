import * as React from "react";
import {
  Button,
  ChakraProvider,
  Heading,
  MenuItem,
  Menu,
  MenuButton,
  MenuItemOption,
  MenuList,
  MenuOptionGroup,
  MenuRadioItemGroup,
  MenuRadioItem,
  VStack,
  Text
} from "@chakra-ui/react";
import { ChevronDownIcon, ViewIcon } from '@/Icons/Icons';

export const Controls = (props) => {
  const { isCheckedFn, properties, hiddenProperties, onChange, menuOptionGroupValue } = props
  return (
    <Menu closeOnSelect={false} size="sm">
      <Button as={MenuButton} size="sm" rightIcon={<ChevronDownIcon />}>Hidden Properties</Button>
      <MenuList>
        <MenuOptionGroup type="checkbox" onChange={(e) => console.log(e)} value={menuOptionGroupValue}>
          {properties.map((property) => {
            const isActive = hiddenProperties[property]
            return <MenuItemOption
              icon={<ViewIcon />}
              value={property}
              onClick={(e) => onChange(e.target.innerHTML)}>{property}
            </MenuItemOption>
          })}
        </MenuOptionGroup>
      </MenuList>
    </Menu>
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
            "> span, chakra-button__icon": {
              display: "contents"
            }
          }}
        >
          <VStack
            align="stretch"
            gap={0}
            textAlign="start"
            gridArea="main"
          >
            <Text>{heading}</Text>
            <Text fontWeight="normal" color="foreground.secondary">{value}</Text>
          </VStack>
          <ChevronDownIcon gridArea="icon" />
        </Button>
      </Menu.Trigger>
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
    </Menu.Root>
  );
}

export const AuthorFilter = (props) => {
  return 1
}

export const ThisPageFilter = (props) => {
  return 1
}