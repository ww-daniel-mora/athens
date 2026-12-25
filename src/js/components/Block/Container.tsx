import React, { forwardRef } from 'react';
import { chakra, VStack, Alert, useToken } from "@chakra-ui/react";
import { ErrorBoundary } from "react-error-boundary";

const ErrorMessage = ({ error }) => {
  return (<Alert.Root ml="4rem" alignItems="flex-start" mr="var(--page-right-gutter-width)" status='error' w="auto" px={2} py={1} my={1}>
    <Alert.Indicator />
    <VStack align="stretch" gap={0}>
      <Alert.Title>An error occurred while rendering this block.</Alert.Title>
      <Alert.Description opacity={0.85} fontSize="sm">{error.toString()}</Alert.Description>
    </VStack>
  </Alert.Root>)
};

export const Container = forwardRef((props, ref) => {
  const { children, isActive, isEditing, isHoveredNotChild, isDragging, isSelected, isOpen, hasChildren, uid, childrenUids, css: cssOverrides, ...rest } = props;
  // v3 has no useTheme() hook exposing resolved token values the way v2 did - useToken(scale, token)
  // resolves specific tokens instead. lineHeights.moderate (1.5) is v3's default-theme equivalent of
  // v2's lineHeights.base (also 1.5) - v2's name doesn't exist in v3's default token set.
  const [fontSizeMd] = useToken("fontSizes", ["md"]);
  const [lineHeightModerate] = useToken("lineHeights", ["moderate"]);
  const [size1] = useToken("sizes", ["1"]);
  const controlHeight = `calc(${fontSizeMd} * ${lineHeightModerate})`;

  return <ErrorBoundary FallbackComponent={ErrorMessage}>
    <chakra.div
      ref={ref}
      className={[
        "block-container",
        isDragging ? "is-dragging" : "",
        isSelected ? "is-selected" : "",
        isOpen ? "is-open" : "",
        isActive && 'is-active',
        isEditing && 'is-editing',
        (hasChildren && isOpen) ? "show-tree-indicator" : "",
        isHoveredNotChild && "is-hovered-not-child",
      ].filter(Boolean).join(' ')}
      opacity={isDragging ? 0.5 : 1}
      data-uid={uid}
      data-childrenuids={childrenUids}
      css={{
        "--control-height": controlHeight,
        position: 'relative',
        mt: 2,
        borderRadius: 'xs',
        transitionProperty: "common",
        transitionDuration: "fast",
        transitionTimingFunction: 'ease-in-out',
        justifyContent: 'flex-start',
        flexDirection: 'column',
        opacity: isDragging ? 0.5 : 1,
        "&.show-tree-indicator:before": {
          content: "''",
          position: "absolute",
          width: "1px",
          left: "calc(1.375em + 1px)",
          top: "2em",
          bottom: "0",
          opacity: "0",
          transform: "translateX(50%)",
          transition: "background-color 0.2s ease-in-out, opacity 0.2s ease-in-out",
          background: "separator.divider",
        },
        "&:hover.show-tree-indicator:before, &:focus-within.show-tree-indicator:before": { opacity: 1 },
        "&:after": {
          content: "''",
          zIndex: 0,
          position: "absolute",
          transitionProperty: "common",
          transitionDuration: "fast",
          transitionTimingFunction: 'ease-in-out',
          left: 0,
          right: 0,
          top: `calc(-${size1} + 1px)`,
          bottom: `calc(-${size1} + 1px)`,
          opacity: 0,
          border: "1px solid transparent",
          pointerEvents: "none",
          borderRadius: "sm",
          transition: "opacity 0.075s ease-in-out",
        },
        "&.is-selected:after": {
          opacity: 0.2,
          bg: "link"
        },
        "&.is-active:after": {
          opacity: 1,
          bg: "interaction.surface.hover",
        },
        "&.is-selected.is-active:after": {
          opacity: 0.4,
          bg: "link",
        },
        "& .user-avatar": {
          position: "absolute",
          left: "4px",
          top: "4px"
        },
        "& .block-body": {
          display: "grid",
          // The `chip` column is `auto`, so it collapses to zero width on
          // every block that has no discussion - which is almost all of
          // them - and only claims space where a CommentChip actually
          // renders. That is what lets the marker be permanently visible
          // without reserving a gutter across the whole outline.
          gridTemplateColumns: "1em auto 1em 1fr auto calc(var(--page-right-gutter-width) / 2) calc(var(--page-right-gutter-width) / 2)",
          gridTemplateRows: "0 1fr auto auto 0",
          gridTemplateAreas:
            `'above above above above above above above'
            'toggle name anchor content chip refs presence'
            'a a a reactions reactions reactions reactions'
            'a a a comments comments b b'
            'below below below below below below below'`,
          borderRadius: "md",
          position: "relative",
        },
        // Placement lives here, next to the grid it belongs to, rather
        // than inside CommentChip - the component should not have to
        // know the name of a grid area defined in this file (same
        // reasoning as .inline-presence below). Without it the chip
        // auto-placed into the first free cell, which put it at the far
        // left of the row, ahead of the bullet.
        "& .block-body > .comment-chip": {
          gridArea: "chip",
          justifySelf: "flex-end",
        },
        "& .block-body > .inline-presence": {
          gridArea: "presence",
          justifySelf: "flex-end",
          // The "presence" grid column is sized for desktop's wide
          // content column (calc(var(--page-right-gutter-width) / 2), a
          // sliver next to a wide 1fr content cell) - confirmed live via
          // doc/adr/0028-mobile-responsive-web.md's own verification that
          // this avatar overlaps real block content once the sidebar fix
          // stops squeezing content to near-zero width (never visible
          // before, since content had no real width to overlap). Hiding
          // below md rather than reworking the grid: a collaborator's
          // live-editing avatar is a nice-to-have presence cue, not core
          // functionality - graceful degradation per the ADR's Rule 2,
          // not a workaround for a fix that should exist instead.
          "@media (max-width: 47.9375em)": {
            display: "none"
          }
        },
        "& .block-body > .block-toggle": {
          opacity: 0
        },
        "& .block-body > .block-toggle:focus": {
          opacity: 1
        },
        "&.is-hovered-not-child > .block-body > .block-toggle, &.is-editing > .block-body > .block-toggle": {
          opacity: "1"
        },
        "& button.block-edit-toggle": {
          position: "absolute",
          appearance: "none",
          width: "100%",
          background: "none",
          border: 0,
          cursor: "text",
          display: "block",
          zIndex: 1,
          top: 0,
          right: 0,
          bottom: 0,
          left: 0,
        },
        "& .block-embed": {
          borderRadius: "sm",
          "--block-surface-color": "background.basement",
          bg: "background.basement",
          // Blocks nested in an embed get normal indentation...
          "& .block-container": { marginLeft: 8 },
          // ...except for the first one, where that would be excessive
          "& > .block-container": { marginLeft: 0.5 },
        },
        "& .block-content": {
          gridArea: "content",
        },
        // Touch targets (P5): a 24px line in a 44px row, and a 44px column for
        // the bullet. The textarea and the rendered text are padded alike so
        // that editing does not move the text.
        "@media (pointer: coarse)": {
          "--control-height": "44px",
          "& .block-body": {
            gridTemplateColumns: "1em auto 44px 1fr auto calc(var(--page-right-gutter-width) / 2) calc(var(--page-right-gutter-width) / 2)",
          },
          "& .block-content textarea, & .block-content > span": {
            paddingBlock: "10px",
          },
          // Under the middle of the bullet.
          "&.show-tree-indicator:before": {
            left: "calc(1em + 21px)",
          },
        },
        // A property's name takes its own line below md. Beside the name, the
        // value of a nested property has no width left on a phone.
        "@media (max-width: 47.9375em)": {
          "& .block-body:has(> .prop-name)": {
            gridTemplateRows: "0 auto 1fr auto auto 0",
            gridTemplateAreas:
              `'above above above above above above above'
              'name name name name name name name'
              'toggle . anchor content chip refs presence'
              'a a a reactions reactions reactions reactions'
              'a a a comments comments b b'
              'below below below below below below below'`,
          },
          "& .block-body > .prop-name": { justifySelf: "start", overflowWrap: "anywhere", whiteSpace: "normal", textAlign: "start" },
        },
        "&.isMenuOpen": { bg: "background.attic" },
        "& .block-container": {
          marginLeft: "2em",
          gridArea: "body"
        },
        "& .block-ref > .block > h2": {
          margin: 0,
        },
        "&:not(:first-of-type):has(> .block-body .block-content .block > h1)": {
          mt: 3
        },
        "&:not(:first-of-type):has(> .block-body .block-content .block > h2)": {
          mt: 3
        },
        "&:not(:first-of-type):has(> .block-body .block-content .block > h3)": {
          mt: 2
        },
        "&:not(:first-of-type):has(> .block-body .block-content .block > h4)": {
          mt: 2
        },
        "&:not(:first-of-type):has(> .block-body .block-content .block > h5)": {
          mt: 1
        },
        "&:not(:first-of-type):has(> .block-body .block-content .block > h6)": {
          mt: 1
        },
        // The block renderer passes time-control highlighting through `css`. In v2 this
        // coexisted with the component's `__css` base layer; after moving the base layer to
        // v3's `css` prop, blindly spreading `rest` replaced the entire layout object.
        ...cssOverrides,
      }}
      {...rest}
    >
      {children}
    </chakra.div>
  </ErrorBoundary>
})
