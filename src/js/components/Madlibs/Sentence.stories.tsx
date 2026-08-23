import * as React from 'react';
import { ChakraProvider, Badge } from '@chakra-ui/react';
import { theme } from '../../theme/theme';
import { Sentence } from './Sentence';
import { FieldSlot } from './FieldSlot';

const withChakra = (children: React.ReactNode) => (
  <ChakraProvider value={theme}>{children}</ChakraProvider>
);

// A plain, static picker stand-in for stories - the real consumer
// (Board's config row) wires each blank to a real TaskEnumPicker; these
// stories are about Sentence's own layout, not picker behavior.
const blank = (label: string, active = false) => (
  <FieldSlot active={active}>
    <Badge size="sm" variant={active ? 'subtle' : 'outline'}>
      {label}
    </Badge>
  </FieldSlot>
);

export const Populated = () =>
  withChakra(
    <Sentence
      items={[
        'Show',
        blank('[[athens/task]]'),
        'as a',
        blank('board'),
        ', sorted by',
        blank(':create/time'),
        blank('desc'),
        ', grouped by',
        blank('task/status'),
        '.',
      ]}
    />
  );

export const Empty = () =>
  withChakra(
    <Sentence
      items={[
        'Show',
        blank('Pick a type…'),
        'as a',
        blank('table'),
      ]}
    />
  );

export const FocusedField = () =>
  withChakra(
    <Sentence
      items={[
        'Show',
        blank('[[athens/task]]', true),
        'as a',
        blank('board'),
      ]}
    />
  );

// Local wrapping under width pressure - matches
// ATHENS_DESIGN_LANGUAGE.md's "rows align to the text baseline and wrap
// locally" foundation.
export const Narrow = () =>
  withChakra(
    <div style={{ width: 220 }}>
      <Sentence
        items={[
          'Show',
          blank('[[athens/task]]'),
          'as a',
          blank('board'),
          ', sorted by',
          blank(':create/time'),
          blank('desc'),
          ', grouped by',
          blank('task/status'),
          '.',
        ]}
      />
    </div>
  );
