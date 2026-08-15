import * as React from 'react';
import { Badge, Flex, Input, InputProps } from '@chakra-ui/react';
import { XmarkVariableIcon } from '@/Icons/Icons';

export interface TaskTagsInputProps {
  value: string[];
  onChange: (tags: string[]) => void;
  placeholder?: string;
  id?: string;
  inputProps?: Partial<InputProps>;
}

// Plain free-text chip entry, no existing-tag autocomplete (out of scope for
// v1 - see the Tasks refactor plan). Typing "," commits the current segment
// as a chip and starts the next; commas are stripped from a tag's own text
// since the delimiter can't also be legal content. Backspace on an empty
// input removes the most recently added chip, matching the usual tag-input
// convention elsewhere on the web.
export const TaskTagsInput = (props: TaskTagsInputProps) => {
  const { value, onChange, placeholder, id, inputProps } = props;
  const [draft, setDraft] = React.useState('');

  const commitDraft = () => {
    const trimmed = draft.replace(/,/g, '').trim();
    setDraft('');
    if (!trimmed || value.includes(trimmed)) return;
    onChange([...value, trimmed]);
  };

  const removeTag = (tag: string) => {
    onChange(value.filter((t) => t !== tag));
  };

  const handleKeyDown = (e: React.KeyboardEvent<HTMLInputElement>) => {
    if (e.key === ',') {
      e.preventDefault();
      commitDraft();
    } else if (e.key === 'Backspace' && draft === '' && value.length > 0) {
      onChange(value.slice(0, -1));
    }
  };

  return (
    <Flex wrap="wrap" align="center" gap={1}>
      {value.map((tag) => (
        <Badge key={tag} size="sm" variant="subtle" display="inline-flex" alignItems="center" gap={1}>
          {tag}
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
        {...inputProps}
      />
    </Flex>
  );
};
