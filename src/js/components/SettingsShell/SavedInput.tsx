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
  // Whether someone typed since the last save, and what went out with that save.
  const isEdited = React.useRef(false);
  const sent = React.useRef<string | null>(null);

  React.useEffect(() => {
    // An answer to an earlier save. That to the last one is still to come.
    if (sent.current !== null && sent.current !== value) return;
    sent.current = null;
    // The answer must not replace what is typed after the save.
    if (!isEdited.current) setText(value);
  }, [value]);

  const save = () => {
    const wanted = text.trim();
    isEdited.current = false;
    if (!wanted) setText(value);
    else if (wanted !== (sent.current ?? value)) {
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
      onChange={e => { isEdited.current = true; setText(e.target.value); }}
      onBlur={save}
      onKeyDown={e => {
        if (e.key !== 'Enter' || e.nativeEvent.isComposing) return;
        // Enter on a text that did not get through sends it again.
        if (!isEdited.current) sent.current = null;
        save();
      }}
    />
  );
});
