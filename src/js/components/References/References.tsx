import type React from 'react';
import { ChevronRightIcon } from '@/Icons/Icons';
import { Button, Box, useDisclosure, Collapsible, Text, VStack, HStack } from '@chakra-ui/react';
import { withErrorBoundary } from 'react-error-boundary';

export const PageReference = ({ children }) => {
  return (
    <Box>
      {children}
    </Box>
  )
}

interface PageReferences {
  children: React.ReactNode,
  extras: React.ReactNode,
  showIfEmpty: boolean,
  count: number,
  title: string,
  defaultIsOpen: boolean,
  onOpen: () => void,
  onClose: () => void,
}

export const ReferenceHeader = ({ onClick, title }) => {
  return <Button
    variant="link"
    onClick={onClick}
    textAlign="left"
    justifyContent="flex-start"
    color="foreground.secondary"
    display="flex"
    // Stable selector for behavior/run-differential.mjs's
    // inline-text-button geometry check (same convention as the
    // hashtag's className="hashtag" in parse_renderer.cljs) - lets the
    // harness assert this renders text-sized, not button-sized, without
    // needing a screenshot and visual judgment.
    className="reference-header"
    // Chakra's default Button *size* (md) applies regardless of
    // variant="link" - 0 16px padding, 40px height, meant for a real
    // clickable control, not a heading-sized piece of text. That
    // inflated box (40px vs the natural ~19px text height) cascaded
    // into extra vertical space below every group heading in Linked
    // References (confirmed directly: getBoundingClientRect measured
    // 40px here against upstream's 19px for the same "Welcome" heading).
    // Same root cause and fix as parse_renderer.cljs's hashtag Button.
    padding={0}
    height="auto"
    minHeight="auto"
  >{title}</Button>
}

export const ReferenceGroup = ({ title, onClickTitle, children }) => {
  return (
    <VStack
      borderTop="1px solid"
      borderColor="separator.divider"
      className="reference-group"
      align="stretch"
      gap={4}
      py={6}
    >
      {title && <ReferenceHeader onClick={onClickTitle} title={title} />}
      {children}
    </VStack>
  )
}

export const ReferenceBlock = ({ children, actions }) => {
  if (actions) {
    return (<HStack pr={2}><Box flex="1 1 100%">{children}</Box> {actions}</HStack>)
  } else {
    return <Box>{children}</Box>
  }
}

const EmptyReferencesNotice = ({ title }: { title: string }) => {
  return (<Text
    background="background.floor"
    color="foreground.secondary"
    borderRadius="md"
    p={4}>
    No {title.toLowerCase()}
  </Text>)
}

export const PageReferences = withErrorBoundary(({ children, count, title, defaultIsOpen, onOpen, onClose, extras }: PageReferences) => {

  const { open, onToggle } = useDisclosure({
    defaultOpen: defaultIsOpen,
    onClose: onClose,
    onOpen: onOpen
  });

  const isShowingContent = open && !!children;

  return (
    <VStack
      align="stretch"
      position="relative"
      gap={0}
    >
      <HStack>
        <Button
          variant="ghost"
          onClick={onToggle}
          flex="1 1 100%"
          borderRadius="sm"
          data-active={isShowingContent || undefined}
          color="foreground.secondary"
          // The open state's fill is darker, which drops secondary text under
          // 4:1 on it in dark mode.
          _active={{ color: "foreground.primary" }}
          textAlign="left"
          justifyContent="flex-start"
          overflow="hidden"
          whiteSpace="nowrap"
          // No explicit size here fell back to Chakra's plain default
          // button typography (fontWeight: 500 "medium", fontSize: 14px
          // "sm") instead of the heading-like weight/size this toggle is
          // meant to have - confirmed directly against upstream, which
          // computes fontWeight: 600, fontSize: 16px for the same
          // "Linked References" button. A distinct gap from the padding/
          // height bugs fixed elsewhere in this file - this one was never
          // resized at all, just never given the intended typography in
          // the first place.
          fontSize="md"
          fontWeight="semibold"
          textTransform="var(--athens-label-case)"
          letterSpacing="var(--athens-label-spacing)"
        >
          <ChevronRightIcon
              transform={open ? "rotate(90deg)" : undefined}
              transitionProperty="common"
              transitionDuration="0.15s"
              transitionTimingFunction="ease-in-out"
              fontSize="sm"
              justifySelf="center"
          />
          {title}
          {!!count && <Text
            marginInlineStart={2}
            minWidth="1.75em"
            textAlign="center"
            background="background.basement"
            borderRadius="full"
            p={1}
            fontSize="sm"
          >{count}</Text>}
        </Button>
        {isShowingContent && extras}
      </HStack>
      {/* lazyMount: a closed list can be long, and is not loaded before it opens. */}
      <Collapsible.Root open={isShowingContent} lazyMount unmountOnExit>
       <Collapsible.Content>
        <VStack
          gap={0}
          pl={4}
          py={0}
          align="stretch"
        >
          {children}
        </VStack>
       </Collapsible.Content>
      </Collapsible.Root>
    </VStack>)
},
  { fallback: <Text>Error displaying references</Text> })
