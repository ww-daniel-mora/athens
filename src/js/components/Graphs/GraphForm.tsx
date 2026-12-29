import * as React from 'react';
import { Button, ButtonGroup, Dialog, Field, Input, Portal, Text, chakra } from '@chakra-ui/react';
import { useBackCloses } from '@/hooks/useBackCloses';
import { sheetContent, sheetPositioner } from '@/utils/bottomSheet';
import { GraphColors } from './GraphColors';
import { GraphColor } from './GraphTile';

export interface GraphFormProps {
  open: boolean;
  /** The colors to choose from. The first one is chosen. */
  colors: GraphColor[];
  onMake: (name: string, color: GraphColor) => void;
  onClose: () => void;
}

export const LONGEST_NAME = 60;

/** The form for a new graph. */
export const GraphForm = ({ open, colors, onMake, onClose }: GraphFormProps) => {
  const [name, setName] = React.useState('');
  const [color, setColor] = React.useState<GraphColor>(colors[0]);
  const input = React.useRef<HTMLInputElement>(null);
  const formId = React.useId();
  useBackCloses(open, onClose);

  React.useEffect(() => {
    if (!open) return;
    setName('');
    setColor(colors[0]);
  }, [open]);

  const make = (e: React.FormEvent) => {
    e.preventDefault();
    if (name.trim()) onMake(name.trim(), color);
  };

  return (
    <Dialog.Root open={open} initialFocusEl={() => input.current} onOpenChange={details => { if (!details.open) onClose(); }}>
      <Portal>
        <Dialog.Backdrop />
        <Dialog.Positioner {...sheetPositioner}>
          <Dialog.Content {...sheetContent}>
            <Dialog.Header>
              <Dialog.Title fontSize="lg" fontWeight="semibold">New graph</Dialog.Title>
            </Dialog.Header>
            <Dialog.Body display="flex" flexDirection="column" gap={5}>
              <chakra.form id={formId} display="flex" flexDirection="column" gap={5} onSubmit={make}>
                <Field.Root>
                  <Field.Label>Name</Field.Label>
                  <Input
                    ref={input}
                    value={name}
                    maxLength={LONGEST_NAME}
                    autoComplete="off"
                    enterKeyHint="done"
                    onChange={e => setName(e.target.value)}
                  />
                </Field.Root>
                <GraphColors colors={colors} color={color} onChange={setColor} />
              </chakra.form>
              <Text color="foreground.secondary" fontSize="sm">It starts empty, and only you can open it. AI agents cannot. You can add people later.</Text>
            </Dialog.Body>
            <Dialog.Footer>
              <ButtonGroup>
                <Button type="button" onClick={onClose}>Cancel</Button>
                <Button type="submit" form={formId} colorPalette="highlight" disabled={!name.trim()}>Make graph</Button>
              </ButtonGroup>
            </Dialog.Footer>
          </Dialog.Content>
        </Dialog.Positioner>
      </Portal>
    </Dialog.Root>
  );
};
