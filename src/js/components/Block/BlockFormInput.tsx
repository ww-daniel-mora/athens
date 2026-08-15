import { Box } from '@chakra-ui/react';

// Chakra v3's Input/Textarea are fixed to their native <input>/<textarea>
// tag (no polymorphic `as` prop, unlike v1/v2's chakra() factory) - a real
// <input> is a void element and throws if given children, which this
// component always does (its whole purpose is wrapping a nested
// editor/block-editor textarea, not being a real input itself). Render a
// plain Box carrying just enough input-like chrome instead of trying to
// coerce Input/Textarea into hosting children.
export const BlockFormInput = ({ children, isMultiline, ...inputProps }) => {
  return (
    <Box
      position="relative"
      height={isMultiline ? 'auto' : undefined}
      py={1}
      px={2}
      border="1px solid"
      borderColor="separator.border"
      borderRadius="sm"
      {...inputProps}
      _focusWithin={{
        shadow: "focus"
      }}
      css={{
        // Both keys were missing `&` (see AllPagesTable.tsx's
        // columnWidthCss for the mechanism).
        "& .block-content": {
          gridArea: "unset",
          minHeight: "unset"
        },
        "& .chakra-avatar__group": {
          position: "absolute",
          right: 0.5,
          top: 0.5
        },
      }}
    >
      {children}
    </Box>
  );
}
