import * as React from 'react';
import { Badge, Box, Flex, Input, InputProps, Portal } from '@chakra-ui/react';
import { XmarkVariableIcon } from '@/Icons/Icons';

export interface TaskTagsInputProps {
  value: string[];
  onChange: (tags: string[]) => void;
  placeholder?: string;
  id?: string;
  inputProps?: Partial<InputProps>;
  // Every distinct tag already used anywhere in the graph (see
  // athens.types.tasks.shared/find-all-known-tags) - what the suggestion
  // dropdown below the input searches while typing. Optional/defaults to
  // none so this component still works standalone (e.g. in a Ladle story)
  // without a live graph to query.
  knownTags?: string[];
  // Tags are real Athens pages (see update-task-tags), not disconnected
  // text - this makes an already-committed chip navigate to its real page
  // on click, same as clicking any other [[link]] would (the click event
  // is forwarded so shift-click-to-open-in-right-sidebar, athens.router/
  // navigate-page's own 2-arity, keeps working the same as every other
  // link in the app). Optional: a tag written before this became a real
  // page reference has nowhere real to navigate to yet, so callers with
  // no live router (e.g. a Ladle story) can simply omit this.
  onTagClick?: (tag: string, e: React.MouseEvent) => void;
}

// Comma-delimited chip entry (unchanged): typing "," commits the current
// segment as a chip and starts the next; commas are stripped from a tag's
// own text since the delimiter can't also be legal content. Backspace on
// an empty input removes the most recently added chip, matching the usual
// tag-input convention elsewhere on the web.
//
// Search-as-you-type suggestions added on top: filters knownTags by the
// current draft (already-added tags excluded) into a small dropdown below
// the input - ArrowUp/Down to highlight, Enter or click to commit a
// suggestion, exactly the same "search over a fixed vocabulary" shape as
// TaskEnumPicker's status/priority/assignee comboboxes, just hand-rolled
// here rather than reusing that Ark UI component - Ark's Combobox models
// one single value, not this input's multi-chip "commit and keep typing
// the next one" shape.
export const TaskTagsInput = (props: TaskTagsInputProps) => {
  const { value, onChange, placeholder, id, inputProps, knownTags = [], onTagClick } = props;
  const [draft, setDraft] = React.useState('');
  const [highlightedIndex, setHighlightedIndex] = React.useState(-1);
  const wrapperRef = React.useRef<HTMLDivElement>(null);
  const [dropdownRect, setDropdownRect] = React.useState<{ top: number; left: number; width: number } | null>(null);

  const suggestions = React.useMemo(() => {
    const needle = draft.trim().toLowerCase();
    if (!needle) return [];
    return knownTags
      .filter((tag) => !value.includes(tag) && tag.toLowerCase().includes(needle))
      .slice(0, 8);
  }, [knownTags, draft, value]);

  React.useEffect(() => {
    setHighlightedIndex(-1);
  }, [suggestions.length, draft]);

  // This field sits inside a generic, shared, not-ours block-content
  // wrapper that clips overflow (same class of ancestor documented in
  // FieldSlot.tsx's own outline-clipping history) - a plain
  // position:absolute dropdown, still a DOM descendant of that wrapper,
  // gets its bottom edge cut off by it (confirmed live: the box's own
  // bottom sat ~11px past the clipping ancestor's). position:absolute
  // only escapes normal flow, not an ancestor's overflow:hidden - only a
  // portal actually gets out from under it. Recomputed on scroll/resize
  // too, same as a real floating-ui-positioned popover would do
  // automatically (TaskEnumPicker gets this for free via Combobox.Positioner;
  // this dropdown is hand-rolled, so it's manual here).
  React.useEffect(() => {
    if (suggestions.length === 0) {
      setDropdownRect(null);
      return;
    }
    const updateRect = () => {
      const el = wrapperRef.current;
      if (!el) return;
      const rect = el.getBoundingClientRect();
      setDropdownRect({ top: rect.bottom, left: rect.left, width: rect.width });
    };
    updateRect();
    window.addEventListener('scroll', updateRect, true);
    window.addEventListener('resize', updateRect);
    return () => {
      window.removeEventListener('scroll', updateRect, true);
      window.removeEventListener('resize', updateRect);
    };
  }, [suggestions.length]);

  const commitTag = (tag: string) => {
    setDraft('');
    setHighlightedIndex(-1);
    const trimmed = tag.replace(/,/g, '').trim();
    if (!trimmed || value.includes(trimmed)) return;
    onChange([...value, trimmed]);
  };

  const commitDraft = () => commitTag(draft);

  const removeTag = (tag: string) => {
    onChange(value.filter((t) => t !== tag));
  };

  const handleKeyDown = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === ',') {
      e.preventDefault();
      commitDraft();
    } else if (e.key === 'ArrowDown' && suggestions.length > 0) {
      e.preventDefault();
      setHighlightedIndex((i) => (i + 1) % suggestions.length);
    } else if (e.key === 'ArrowUp' && suggestions.length > 0) {
      e.preventDefault();
      setHighlightedIndex((i) => (i <= 0 ? suggestions.length - 1 : i - 1));
    } else if (e.key === 'Enter' && highlightedIndex >= 0 && suggestions[highlightedIndex]) {
      e.preventDefault();
      commitTag(suggestions[highlightedIndex]);
    } else if (e.key === 'Escape' && suggestions.length > 0) {
      // Close the suggestion list without cancelling the whole creation
      // flow - only stop propagation when there's actually a list open to
      // dismiss, so an ordinary Esc-to-cancel with no suggestions showing
      // still reaches task-creating-el's own Escape handler.
      e.stopPropagation();
      setHighlightedIndex(-1);
    } else if (e.key === 'Backspace' && draft === '' && value.length > 0) {
      // This field already handled the Backspace itself (removing one
      // chip, the natural per-unit deletion for a multi-value field) -
      // stop it here so the ancestor mad-libs stepper (athens.madlibs.
      // stepper/keyboard-driver) doesn't also see it and, reading its own
      // stale pre-dispatch `tags` value, wipe the whole array in the same
      // keystroke.
      e.stopPropagation();
      onChange(value.slice(0, -1));
    }
  };

  return (
    <Box ref={wrapperRef} position="relative">
      <Flex wrap="wrap" align="center" gap={1}>
        {value.map((tag) => (
          <Badge key={tag} size="sm" variant="subtle" display="inline-flex" alignItems="center" gap={1}>
            <Box
              as="span"
              cursor={onTagClick ? 'pointer' : undefined}
              _hover={onTagClick ? { textDecoration: 'underline' } : undefined}
              onClick={onTagClick ? (e) => onTagClick(tag, e) : undefined}
            >
              {tag}
            </Box>
            <XmarkVariableIcon
              boxSize={3}
              cursor="pointer"
              onClick={() => removeTag(tag)}
            />
          </Badge>
        ))}
        <Input
          id={id}
          value={draft}
          placeholder={value.length === 0 ? placeholder : undefined}
          onChange={(e) => setDraft(e.target.value)}
          onKeyDown={handleKeyDown}
          onBlur={commitDraft}
          variant="flushed"
          size="sm"
          flex="1 1 6em"
          minWidth="6em"
          // variant="flushed" zeroes px in Chakra's own recipe (confirmed by
          // reading input.js directly) - fine for its usual standalone
          // context, but here it put the first typed character right
          // against this field's own edge. px=2 matches Combobox.Input's
          // own sm-size horizontal padding (--combobox-input-padding-x:
          // spacing.2) - the assignee/status/priority fields next to this
          // one all get that for free from Combobox's recipe; this
          // hand-rolled Input needs it set explicitly.
          px={2}
          {...inputProps}
        />
      </Flex>
      {suggestions.length > 0 && dropdownRect && (
        <Portal>
          <Box
            position="fixed"
            top={`${dropdownRect.top}px`}
            left={`${dropdownRect.left}px`}
            minWidth={`${dropdownRect.width}px`}
            // A literal number, not a Chakra zIndex token - no existing
            // token usage anywhere in this codebase to confirm one
            // resolves correctly (see this session's history of Chakra
            // v3 tokens silently not applying). Now portaled to
            // document.body, escaping every stacking context within the
            // block tree, so a plain high value is enough.
            zIndex={1400}
            mt={1}
            bg="background.attic"
            borderWidth="1px"
            borderColor="separator.border"
            borderRadius="sm"
            boxShadow="menu"
          >
            {suggestions.map((tag, index) => (
              <Box
                key={tag}
                px={2}
                py={1}
                fontSize="sm"
                cursor="pointer"
                bg={index === highlightedIndex ? 'interaction.surface' : 'transparent'}
                // mousedown (not click) + preventDefault stops the Input
                // from ever blurring in the first place - without this, the
                // Input's own onBlur={commitDraft} fires first (mousedown
                // moves focus before click does), committing the raw typed
                // draft a beat before this handler runs, so both a wrong
                // free-text chip AND the real suggestion would get added.
                onMouseDown={(e) => {
                  e.preventDefault();
                  commitTag(tag);
                }}
              >
                {tag}
              </Box>
            ))}
          </Box>
        </Portal>
      )}
    </Box>
  );
};
