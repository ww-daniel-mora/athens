import * as React from 'react';
import { Box, Button, ButtonGroup, Dialog, Field, Input, Portal, RadioCard, Text, chakra } from '@chakra-ui/react';
import { useBackCloses } from '@/hooks/useBackCloses';
import { sheetContent, sheetPositioner } from '@/utils/bottomSheet';
import { GraphColor } from './GraphTile';

export interface GraphFormProps {
  open: boolean;
  /** Whether it is for a graph that is not there yet. */
  isNew: boolean;
  name: string;
  color: GraphColor;
  /** The colors to choose from. */
  colors: GraphColor[];
  /** For someone who may not change it. */
  readOnly?: boolean;
  onSave: (name: string, color: GraphColor) => void;
  onClose: () => void;
  /** What else there is to set for a graph that is there. It is not part of what is saved. */
  children?: React.ReactNode;
}

const LONGEST = 60;

/** The name and the color of a graph, with its other settings below. */
export const GraphForm = ({ open, isNew, name, color, colors, readOnly = false, onSave, onClose, children }: GraphFormProps) => {
  const [newName, setNewName] = React.useState(name);
  const [newColor, setNewColor] = React.useState<GraphColor>(color);
  const input = React.useRef<HTMLInputElement>(null);
  const content = React.useRef<HTMLDivElement>(null);
  const formId = React.useId();
  useBackCloses(open, onClose);

  React.useEffect(() => {
    if (!open) return;
    setNewName(name);
    setNewColor(color);
    // Only what it opens with: a new list of graphs does not undo what someone typed.
  }, [open]);

  const canSave = !!newName.trim() && (isNew || newName.trim() !== name || newColor !== color);

  const save = (e: React.FormEvent) => {
    e.preventDefault();
    if (canSave) onSave(newName.trim(), newColor);
  };

  return (
    <Dialog.Root open={open} initialFocusEl={() => (isNew ? input.current : content.current)} onOpenChange={details => { if (!details.open) onClose(); }}>
      <Portal>
        <Dialog.Backdrop />
        <Dialog.Positioner {...sheetPositioner}>
          <Dialog.Content ref={content} {...sheetContent}>
            <Dialog.Header>
              <Dialog.Title fontSize="lg" fontWeight="semibold">{isNew ? 'New graph' : `Settings of ${name}`}</Dialog.Title>
            </Dialog.Header>
            <Dialog.Body display="flex" flexDirection="column" gap={5}>
              <chakra.form id={formId} display="flex" flexDirection="column" gap={5} onSubmit={save}>
                <Field.Root readOnly={readOnly}>
                  <Field.Label>Name</Field.Label>
                  <Input
                    ref={input}
                    value={newName}
                    maxLength={LONGEST}
                    autoComplete="off"
                    enterKeyHint="done"
                    onChange={e => setNewName(e.target.value)}
                  />
                  {readOnly && <Field.HelperText color="foreground.secondary">Only an owner can change the name and the color.</Field.HelperText>}
                </Field.Root>
                {!readOnly && (
                  <RadioCard.Root value={newColor} onValueChange={details => setNewColor(details.value as GraphColor)}>
                    <RadioCard.Label>Color</RadioCard.Label>
                    <Box display="flex" flexWrap="wrap" gap={3}>
                      {colors.map(choice => (
                        <RadioCard.Item
                          key={choice}
                          value={choice}
                          position="relative"
                          flex="none"
                          width="44px"
                          height="44px"
                          border="none"
                          borderRadius="md"
                          cursor="pointer"
                          backgroundColor={`graph.${choice}`}
                          _checked={{ outline: '2px solid', outlineColor: 'foreground.primary', outlineOffset: '2px', boxShadow: 'none' }}
                          _focusWithin={{ boxShadow: 'focus' }}
                        >
                          <RadioCard.ItemHiddenInput aria-label={choice} />
                        </RadioCard.Item>
                      ))}
                    </Box>
                  </RadioCard.Root>
                )}
              </chakra.form>
              {isNew
                ? <Text color="foreground.secondary" fontSize="sm">It starts empty, and only you can open it. AI agents cannot. You can add people later.</Text>
                : children}
            </Dialog.Body>
            <Dialog.Footer>
              <ButtonGroup>
                <Button type="button" onClick={onClose}>{!isNew && !canSave ? 'Close' : 'Cancel'}</Button>
                {!readOnly && (
                  <Button type="submit" form={formId} colorPalette="highlight" disabled={!canSave}>{isNew ? 'Make graph' : 'Save'}</Button>
                )}
              </ButtonGroup>
            </Dialog.Footer>
          </Dialog.Content>
        </Dialog.Positioner>
      </Portal>
    </Dialog.Root>
  );
};
