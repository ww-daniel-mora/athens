import * as React from 'react';
import { Flex, Heading, VStack, IconButton, Box, Collapsible, useDisclosure } from '@chakra-ui/react';
import { forwardRef } from 'react';
import { ChevronDownVariableIcon } from '@/Icons/Icons';

const WidgetContext = React.createContext(null)

const useWidget = (props) => {
  const { defaultIsOpen } = props;
  // v3's useDisclosure: isOpen -> open, defaultIsOpen -> defaultOpen.
  const { open, onToggle, onClose } = useDisclosure({ defaultOpen: defaultIsOpen });

  return {
    isOpen: open, onToggle, onClose
  }
}

export const Widget = forwardRef((props, ref) => {
  const { children, defaultIsOpen, ...rest } = props;

  return (<WidgetContext.Provider value={useWidget({ defaultIsOpen })}>
    <VStack align="stretch" gap={0} {...rest} ref={ref}>
      {children}
    </VStack>
  </WidgetContext.Provider>)
})

export const WidgetTitle = forwardRef(({ children, ...rest }, ref) => {
  return (<Heading
    ref={ref}
    color="foreground.secondary"
    size="xs"
    flex={1}
    {...rest}
  >{children}</Heading>)
})

export const WidgetHeader = forwardRef(({ children, title, ...rest }, ref) => {
  return (
    <Flex align="center" justify="space-between" gap={1} {...rest} ref={ref}>
      {typeof title === "string" ? <WidgetTitle>{title}</WidgetTitle> : title}
      {children}
    </Flex>
  )
})

export const WidgetBody = forwardRef(({ children, ...rest }, ref) => {
  const { isOpen } = React.useContext(WidgetContext);

  return (
    <Collapsible.Root open={isOpen}>
      <Collapsible.Content>
        <Box {...rest} ref={ref}>
          {children}
        </Box>
      </Collapsible.Content>
    </Collapsible.Root>
  )
})

export const WidgetToggle = forwardRef((props, ref) => {
  const { onClick, ...rest } = props;
  const { isOpen, onToggle } = React.useContext(WidgetContext);

  return (
    <IconButton
      ref={ref}
      aria-label="Toggle Widget"
      variant="ghost"
      colorPalette="subtle"
      size="xs"
      css={{
        // Missing `&` meant this generated no CSS at all (see
        // AllPagesTable.tsx's columnWidthCss for the mechanism) - the
        // chevron never rotated to reflect open/closed state, always
        // rendering in its default orientation regardless of isOpen.
        "& svg": {
          transition: "transform 0.2s",
          transform: isOpen ? "rotate(0deg)" : "rotate(180deg)",
        },
      }}
      onClick={() => {
        onToggle();
        if (onClick) {
            onClick();
        } else {
            alert("Pass onClick to WidgetToggle");
        }
      }}
      {...rest}
    >
      <ChevronDownVariableIcon />
    </IconButton>
  )
})

export const WidgetSection = forwardRef(({ children, ...rest }, ref) => {
  return (
    <Box {...rest} ref={ref}>
      {children}
    </Box>
  )
});