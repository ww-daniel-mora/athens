import React from 'react';
import { Box, Text, HStack, Textarea, Button, IconButton } from '@chakra-ui/react'
import { ContextMenuContext } from '@/App/ContextMenuContext';
import { withErrorBoundary } from "react-error-boundary";
import { EllipsisHorizontalIcon } from '@/Icons/Icons';

interface InlineCommentInputProps {
  onSubmitComment: (comment: string) => void
}

const sanitizeCommentString = (comment: string) => comment.trim().replace(/\n/g, ' ')

export const InlineCommentInput = ({ onSubmitComment }: InlineCommentInputProps) => {
  const [commentString, setCommentString] = React.useState('');
  const textareaRef = React.useRef(null);

  const handleSubmitComment = (e) => {
    e.preventDefault();
    onSubmitComment(sanitizeCommentString(commentString));
    setCommentString('');
    textareaRef.current.value = '';
    textareaRef.current.focus();
  }

  return (<HStack align="stretch" _first={{ mt: 4 }}>
    <Textarea
      placeholder="Comment"
      enterKeyHint="send"
      autoCapitalize="sentences"
      defaultValue={commentString}
      m={0}
      variant="filled"
      ref={textareaRef}
      onChange={(e) => setCommentString(e.target.value)}
      onKeyDown={(e) => {
        // If pressing enter (but not also shift)
        if (e.key === 'Enter' && !e.shiftKey) {
          handleSubmitComment(e)
        }
      }}
    />
    <Button
      height="auto"
      onClick={(e) => handleSubmitComment(e)}
      disabled={!commentString}
    >Send</Button>
  </HStack>)
}

/**
 * A comment's own actions menu.
 *
 * Renders an ellipsis, NOT the block bullet (@/Block/Anchor) it used to
 * borrow. A comment reusing the outliner's bullet made it read as a
 * stray block that had somehow ended up inside the thread - speech, not
 * outline content, is the thing being rendered here. It also announced
 * itself as "Block anchor" until a caller happened to override the
 * label.
 *
 * Quiet until wanted: hidden except on hover of the comment row, while
 * focused, or while its own menu is open - so it never competes with the
 * message text, but is still reachable by keyboard.
 */
export const CommentAnchor = ({ menu, ...boxProps }) => {
  const ref = React.useRef();
  const { addToContextMenu, getIsMenuOpen } = React.useContext(ContextMenuContext);
  const isMenuOpen = getIsMenuOpen(ref);

  const MenuItems = () => {
    return menu
  }

  return <IconButton
    className="comment-actions"
    ref={ref}
    aria-label="Comment actions"
    variant="ghost"
    size="xs"
    colorPalette="subtle"
    gridArea="anchor"
    alignSelf="flex-start"
    color="foreground.tertiary"
    opacity={isMenuOpen ? 1 : 0}
    transitionProperty="opacity"
    transitionDuration="fast"
    transitionTimingFunction="ease-in-out"
    _focusVisible={{ opacity: 1 }}
    css={{ ".notification:hover &, .comment-row:hover &": { opacity: 1 } }}
    onClick={(event) => {
      addToContextMenu({ event, ref, component: MenuItems, anchorEl: ref, key: "comment" })
    }}
    {...boxProps}
  >
    <EllipsisHorizontalIcon />
  </IconButton>
}

const CommentErrorMessage = () => <Text color="foreground.secondary" display="block" p={2} borderRadius="sm">Couldn't show this comment</Text>;

export const CommentContainer = withErrorBoundary(({ children, menu, isFollowUp }) => {
  const ref = React.useRef();
  const { addToContextMenu, getIsMenuOpen } = React.useContext(ContextMenuContext);
  const isMenuOpen = getIsMenuOpen(ref);

  const MenuItems = () => {
    return menu
  }

  return <Box
    ref={ref}
    // Hover scope for the actions ellipsis (see CommentAnchor).
    className="comment-row"
    bg={isMenuOpen ? "interaction.surface.hover" : undefined}
    borderRadius="sm"
    transitionProperty="colors"
    transitionDuration="fastest"
    m={-1}
    p={1}
    mt={isFollowUp ? 0 : 2}
    alignItems="stretch"
    justifyContent="stretch"
    rowGap={0}
    columnGap={2}
    display="grid"
    // Three columns, matching the three the areas below actually name.
    // This said "auto 1fr" - two - so the refs/reactions column was
    // implicitly sized by auto-placement rather than by anything anyone
    // chose.
    gridTemplateColumns="auto 1fr auto"
    gridTemplateRows="auto auto auto"
    gridTemplateAreas={`
    'byline byline byline'
    'anchor comment refs'
    '_ reactions reactions'`}
    onContextMenu={(event) => {
      addToContextMenu({ event, ref, component: MenuItems, key: "comment", isExclusive: true })
    }}
    _first={{
      borderTopWidth: 0
    }}
    css={{
      // Both keys were missing `&` (the first needed it as a prefix for
      // the child combinator, the second needed it to anchor :hover to
      // this element rather than being an invalid bare pseudo-class key)
      // - see AllPagesTable.tsx's columnWidthCss for the mechanism.
      "& > button.anchor:not([data-active])": {
        color: "foreground.tertiary"
      },
      "&:hover > button.anchor": {
        color: "foreground.secondary"
      },
    }}
  >
    {children}
  </Box>
}, { fallback: <CommentErrorMessage /> });
