import React from 'react';
import { Portal, Dialog, Button, ButtonGroup, Field, Input, Text } from "@chakra-ui/react"
import { BackCloses } from '@/Layout/BackCloses';
import { sheetContent, sheetPositioner } from '@/utils/bottomSheet';

// A one-field naming dialog - e.g. "Name this type" when making a type
// from a block's properties (ADR-0008). Controlled by the caller like
// Confirmation: isOpen/onClose, and onSubmit receives the trimmed name.
export const NamePrompt = ({
  isOpen,
  title,
  message,
  label,
  defaultValue,
  submitText,
  onSubmit,
  onClose
}) => {
  const [value, setValue] = React.useState(defaultValue || '');
  const inputRef = React.useRef(null);

  React.useEffect(() => {
    if (isOpen) setValue(defaultValue || '');
  }, [isOpen, defaultValue]);

  const trimmed = value.trim();
  const submit = () => {
    if (!trimmed) return;
    onSubmit(trimmed);
    onClose();
  };

  return (<>
    <BackCloses open={isOpen} onClose={onClose} />
    <Dialog.Root
    open={isOpen}
    initialFocusEl={() => inputRef.current}
    onOpenChange={(details) => { if (!details.open) onClose(); }}
  >
    <Portal>
      <Dialog.Backdrop />
      <Dialog.Positioner {...sheetPositioner}>
        <Dialog.Content {...sheetContent}>
          {title &&
            <Dialog.Header fontSize='lg' fontWeight='semibold'>
              {title}
            </Dialog.Header>
          }
          <Dialog.Body display="flex" flexDirection="column" gap={3}>
            {message && <Text color="foreground.secondary">{message}</Text>}
            <Field.Root>
              <Field.Label>{label || 'Name'}</Field.Label>
              <Input
                ref={inputRef}
                enterKeyHint="done"
                value={value}
                onChange={(e) => setValue(e.target.value)}
                onKeyDown={(e) => {
                  if (e.key === 'Enter') {
                    e.preventDefault();
                    submit();
                  }
                }}
              />
            </Field.Root>
          </Dialog.Body>
          <Dialog.Footer>
            <ButtonGroup>
              <Button onClick={onClose}>Cancel</Button>
              <Button
                colorPalette="highlight"
                disabled={!trimmed}
                onClick={submit}>
                {submitText || 'Save'}
              </Button>
            </ButtonGroup>
          </Dialog.Footer>
        </Dialog.Content>
      </Dialog.Positioner>
    </Portal>
  </Dialog.Root>
  </>);
}
