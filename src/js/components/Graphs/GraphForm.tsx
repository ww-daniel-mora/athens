import * as React from 'react';
import { Box, Button, ButtonGroup, Dialog, Field, Input, Portal, RadioCard, Text, chakra } from '@chakra-ui/react';
import { useBackCloses } from '@/hooks/useBackCloses';
import { sheetContent, sheetPositioner } from '@/utils/bottomSheet';
import { GraphColor } from './GraphTile';

export interface GraphFormProps {
  open: boolean;
  /** Whether it is for a graph that is not there yet. */
  isNew: boolean;
  name?: string;
  color?: GraphColor;
  /** The colors to choose from. The first is that of a new graph. */
  colors: GraphColor[];
  /** The names of who is in it, for a graph that is there. */
  people?: string[];
  /** For someone who may not change it. */
  readOnly?: boolean;
  onSave: (name: string, color: GraphColor) => void;
  onClose: () => void;
}

const LONGEST = 60;

/** The name, the color and the people of a graph. */
export const GraphForm = ({ open, isNew, name = '', color, colors, people = [], readOnly = false, onSave, onClose }: GraphFormProps) => {
  const [newName, setNewName] = React.useState(name);
  const [newColor, setNewColor] = React.useState<GraphColor>(color ?? colors[0]);
  const input = React.useRef<HTMLInputElement>(null);
  useBackCloses(open, onClose);

  React.useEffect(() => {
    if (!open) return;
    setNewName(name);
    setNewColor(color ?? colors[0]);
    // Only what it opens with: a new list of graphs does not undo what someone typed.
  }, [open]);

  const save = (e: React.FormEvent) => {
    e.preventDefault();
    if (newName.trim()) onSave(newName.trim(), newColor);
  };

  return (
    <Dialog.Root open={open} initialFocusEl={() => input.current} onOpenChange={details => { if (!details.open) onClose(); }}>
      <Portal>
        <Dialog.Backdrop />
        <Dialog.Positioner {...sheetPositioner}>
          <Dialog.Content {...sheetContent}>
            <chakra.form display="contents" onSubmit={save}>
              <Dialog.Header>
                <Dialog.Title fontSize="lg" fontWeight="semibold">{isNew ? 'New graph' : `Settings of ${name}`}</Dialog.Title>
              </Dialog.Header>
              <Dialog.Body display="flex" flexDirection="column" gap={5}>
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
                {isNew
                  ? <Text color="foreground.secondary" fontSize="sm">It starts empty, and only you can open it. AI agents cannot.</Text>
                  : (
                    <Box>
                      <Text fontWeight="medium" fontSize="sm">People</Text>
                      <Text color="foreground.secondary" fontSize="sm">{people.join(', ')}</Text>
                      <Text color="foreground.secondary" fontSize="sm">Everyone here can read and change all of it.</Text>
                    </Box>
                  )}
              </Dialog.Body>
              <Dialog.Footer>
                <ButtonGroup>
                  <Button type="button" onClick={onClose}>{readOnly ? 'Close' : 'Cancel'}</Button>
                  {!readOnly && (
                    <Button type="submit" colorPalette="highlight" disabled={!newName.trim()}>{isNew ? 'Make graph' : 'Save'}</Button>
                  )}
                </ButtonGroup>
              </Dialog.Footer>
            </chakra.form>
          </Dialog.Content>
        </Dialog.Positioner>
      </Portal>
    </Dialog.Root>
  );
};
