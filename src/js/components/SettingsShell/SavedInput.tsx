import * as React from 'react';
import { Input, InputProps } from '@chakra-ui/react';

export interface SavedInputProps extends Omit<InputProps, 'value' | 'onChange'> {
  value: string;
  /** Gets the new text, without space around it. */
  onSave: (text: string) => void;
}

/**
 * A field that saves itself: with Enter, when you leave it, and when it goes away. An empty text is not saved, and the
 * field shows what it had.
 */
export const SavedInput = React.forwardRef<HTMLInputElement, SavedInputProps>(({ value, onSave, ...props }, ref) => {
  const [text, setText] = React.useState(value);
  React.useEffect(() => setText(value), [value]);

  // Enter, and then leaving, is one save.
  const sent = React.useRef<string | null>(null);
  const save = () => {
    const wanted = text.trim();
    if (!wanted) setText(value);
    else if (wanted !== value && wanted !== sent.current) {
      sent.current = wanted;
      onSave(wanted);
    }
  };
  const latestSave = React.useRef(save);
  latestSave.current = save;
  React.useEffect(() => () => latestSave.current(), []);

  return (
    <Input
      ref={ref}
      autoComplete="off"
      enterKeyHint="done"
      {...props}
      value={text}
      onChange={e => setText(e.target.value)}
      onFocus={() => { sent.current = null; }}
      onBlur={save}
      onKeyDown={e => { if (e.key === 'Enter' && !e.nativeEvent.isComposing) save(); }}
    />
  );
});
