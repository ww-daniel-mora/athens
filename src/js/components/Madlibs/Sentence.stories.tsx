import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { Badge } from '@chakra-ui/react';
import { Sentence } from './Sentence';
import { FieldSlot } from './FieldSlot';

const meta = preview.meta({ component: Sentence });

// A plain, static picker stand-in for stories - the real consumer
// (Board's config row) wires each blank to a real EnumPicker; these
// stories are about Sentence's own layout, not picker behavior.
const blank = (label: string, active = false) => (
  <FieldSlot active={active}>
    <Badge size="sm" variant={active ? 'subtle' : 'outline'}>
      {label}
    </Badge>
  </FieldSlot>
);

export const Populated = meta.story({ render: () => <Sentence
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
    /> });

export const Empty = meta.story({ render: () => <Sentence
      items={[
        'Show',
        blank('Pick a type…'),
        'as a',
        blank('table'),
      ]}
    /> });

export const FocusedField = meta.story({ render: () => <Sentence
      items={[
        'Show',
        blank('[[athens/task]]', true),
        'as a',
        blank('board'),
      ]}
    /> });

// Local wrapping under width pressure - matches
// ATHENS_DESIGN_LANGUAGE.md's "rows align to the text baseline and wrap
// locally" foundation.
export const Narrow = meta.story({ render: () => <div style={{ width: 220 }}>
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
    </div> });
