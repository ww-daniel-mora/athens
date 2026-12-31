import * as React from 'react';
import { Button, ButtonGroup, Dialog, Field, Input, NativeSelectField, NativeSelectIndicator, NativeSelectRoot, Portal, chakra } from '@chakra-ui/react';
import { useBackCloses } from '@/hooks/useBackCloses';
import { sheetContent, sheetPositioner } from '@/utils/bottomSheet';

export interface Provider {
  name: string;
  address: string;
  model: string;
}

export interface ProviderFormProps {
  open: boolean;
  /** The providers to choose from. The first one is chosen. Any other can be typed. */
  choices: Provider[];
  onAdd: (provider: Provider & { key?: string }) => void;
  onClose: () => void;
}

const OTHER: Provider = { name: '', address: '', model: '' };

const hostOf = (address: string) => {
  try { return new URL(address).host; } catch { return address; }
};

/** The form for another provider of a model. */
export const ProviderForm = ({ open, choices, onAdd, onClose }: ProviderFormProps) => {
  const [chosen, setChosen] = React.useState(0);
  const [address, setAddress] = React.useState('');
  const [model, setModel] = React.useState('');
  const [key, setKey] = React.useState('');
  const first = React.useRef<HTMLSelectElement>(null);
  const formId = React.useId();
  useBackCloses(open, onClose);

  const choose = (n: number) => {
    const choice = choices[n] ?? OTHER;
    setChosen(n);
    setAddress(choice.address);
    setModel(choice.model);
    // A key is for one provider.
    setKey('');
  };
  React.useEffect(() => { if (open) choose(0); }, [open]);

  const known = choices[chosen];
  // The providers to choose from all ask for a key.
  const isComplete = Boolean(address.trim() && model.trim() && (!known || key.trim()));

  const add = (e: React.FormEvent) => {
    e.preventDefault();
    if (!isComplete) return;
    onAdd({
      name: known?.name ?? hostOf(address.trim()),
      address: address.trim(),
      model: model.trim(),
      ...(key.trim() && { key: key.trim() }),
    });
  };

  return (
    <Dialog.Root open={open} initialFocusEl={() => first.current} onOpenChange={details => { if (!details.open) onClose(); }}>
      <Portal>
        <Dialog.Backdrop />
        <Dialog.Positioner {...sheetPositioner}>
          <Dialog.Content {...sheetContent}>
            <Dialog.Header>
              <Dialog.Title fontSize="lg" fontWeight="semibold">Add provider</Dialog.Title>
            </Dialog.Header>
            <Dialog.Body>
              <chakra.form id={formId} display="flex" flexDirection="column" gap={5} onSubmit={add}>
                <Field.Root>
                  <Field.Label>Provider</Field.Label>
                  <NativeSelectRoot>
                    <NativeSelectField ref={first} value={chosen} onChange={e => choose(Number(e.target.value))}>
                      {choices.map(({ name }, n) => <option key={name} value={n}>{name}</option>)}
                      <option value={choices.length}>Other</option>
                    </NativeSelectField>
                    <NativeSelectIndicator />
                  </NativeSelectRoot>
                </Field.Root>
                {!known && (
                  <Field.Root>
                    <Field.Label>Address</Field.Label>
                    <Input type="url" inputMode="url" autoComplete="off" value={address} onChange={e => setAddress(e.target.value)} />
                  </Field.Root>
                )}
                <Field.Root>
                  <Field.Label>Model</Field.Label>
                  <Input autoComplete="off" value={model} onChange={e => setModel(e.target.value)} />
                </Field.Root>
                <Field.Root>
                  <Field.Label>Key</Field.Label>
                  <Input
                    type="password"
                    autoComplete="new-password"
                    enterKeyHint="done"
                    placeholder={known ? undefined : 'None'}
                    value={key}
                    onChange={e => setKey(e.target.value)}
                  />
                </Field.Root>
              </chakra.form>
            </Dialog.Body>
            <Dialog.Footer>
              <ButtonGroup>
                <Button type="button" onClick={onClose}>Cancel</Button>
                <Button type="submit" form={formId} colorPalette="highlight" disabled={!isComplete}>Add</Button>
              </ButtonGroup>
            </Dialog.Footer>
          </Dialog.Content>
        </Dialog.Positioner>
      </Portal>
    </Dialog.Root>
  );
};
