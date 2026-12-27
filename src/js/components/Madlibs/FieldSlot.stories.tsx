import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { FieldSlot } from './FieldSlot';

const meta = preview.meta({ component: FieldSlot });

export const ActiveTitle = meta.story({ render: () => <FieldSlot active wide>
      <span>Follow up with Sarah on Q3 roadmap</span>
    </FieldSlot> });

export const InactiveTitle = meta.story({ render: () => <FieldSlot wide={false}>
      <span>Follow up with Sarah on Q3 roadmap</span>
    </FieldSlot> });

export const ActiveEmpty = meta.story({ render: () => <FieldSlot active wide>
      <span>&nbsp;</span>
    </FieldSlot> });

// The exact scenario that took a whole session to diagnose: an ancestor
// with overflow:hidden clipping right at the field's own edge. Regenerate
// this any time a similar report comes in - much faster than booting the
// full app, creating a real task, and hand-walking the DOM.
export const ActiveInsideClippingAncestor = meta.story({ render: () => <div style={{ overflow: 'hidden', padding: 0, width: 260, background: '#eee' }}>
      <FieldSlot active wide>
        <span>Follow up with Sarah on Q3 roadmap</span>
      </FieldSlot>
    </div> });

// Board's own field shape - non-wide (a picker, not a title textarea),
// same active/inactive treatment.
export const ActiveNonTitleField = meta.story({ render: () => <FieldSlot active>
      <span>[[athens/task]]</span>
    </FieldSlot> });
