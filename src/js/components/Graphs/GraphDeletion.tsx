import * as React from 'react';
import { Button, ButtonGroup, Field, Input, Text, chakra } from '@chakra-ui/react';

export interface GraphDeletionProps {
  name: string;
  /** How many others are in the graph. */
  others: number;
  /** Whether the server is at it. */
  isDeleting: boolean;
  /** Why it was refused. */
  error?: string | null;
  onDelete: () => void;
}

const whoLosesIt = (others: number) => {
  if (others === 0) return 'You lose it at once';
  return others === 1 ? 'You and the other person in it lose it at once' : `You and the ${others} others in it lose it at once`;
};

/** Deletes a graph, after its name was typed. */
export const GraphDeletion = ({ name, others, isDeleting, error, onDelete }: GraphDeletionProps) => {
  const [asked, setAsked] = React.useState(false);
  const [typed, setTyped] = React.useState('');
  const isSame = typed.trim() === name;

  const show = (shown: boolean) => {
    setAsked(shown);
    setTyped('');
  };

  const submit = (e: React.FormEvent) => {
    e.preventDefault();
    if (isSame && !isDeleting) onDelete();
  };

  if (!asked) {
    return (
      <Button variant="ghost" size="sm" minHeight="44px" alignSelf="flex-start" marginStart={-3} color="error" onClick={() => show(true)}>
        Delete this graph
      </Button>
    );
  }
  return (
    <chakra.form onSubmit={submit} display="flex" flexDirection="column" gap={3}>
      <Text fontWeight="medium" fontSize="sm">Delete this graph</Text>
      <Text fontSize="sm">
        {whoLosesIt(others)}, with every page, its history and its uploaded files. Nobody can bring it back, not even an admin.
      </Text>
      <Field.Root>
        <Field.Label display="block" overflowWrap="anywhere">Type <b>{name}</b> to delete it</Field.Label>
        <Input
          autoFocus
          value={typed}
          autoComplete="off"
          autoCapitalize="none"
          spellCheck={false}
          enterKeyHint="done"
          onChange={e => setTyped(e.target.value)}
        />
      </Field.Root>
      {error && <Text role="alert" color="error" fontSize="sm">{error}</Text>}
      <ButtonGroup>
        <Button type="submit" size="sm" minHeight="44px" variant="outline" color="error" borderColor="error" disabled={!isSame} loading={isDeleting} loadingText="Deleting">
          Delete for good
        </Button>
        <Button type="button" size="sm" minHeight="44px" variant="ghost" disabled={isDeleting} onClick={() => show(false)}>Keep it</Button>
      </ButtonGroup>
    </chakra.form>
  );
};
