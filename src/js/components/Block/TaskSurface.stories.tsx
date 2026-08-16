import * as React from 'react';
import type { Story } from '@ladle/react';
import { Badge, Button, ChakraProvider, Text } from '@chakra-ui/react';
import { theme } from '../../theme/theme';
import { TaskSurface, TaskDensity } from './TaskSurface';
import { Taskbox } from './Taskbox';

const statuses = ['To Do', 'Doing', 'Blocked', 'Done', 'Cancelled'];

const Example = ({ density = 'inline', creating = false }: { density?: TaskDensity; creating?: boolean }) => {
  const [status, setStatus] = React.useState('To Do');
  return (
    <ChakraProvider value={theme}>
      <div style={{ maxWidth: density === 'compact' ? 280 : 720, padding: 24 }}>
        <TaskSurface
          density={density}
          creating={creating}
          status={<Taskbox status={status} options={statuses} onChange={setStatus} />}
          title={<Text fontWeight="medium">Write the launch notes</Text>}
          metadata={<><Badge>High</Badge><Text>Tomorrow</Text><Badge>product</Badge><Text>@Daniel</Text></>}
          action={<Button size="xs" variant="ghost">Details</Button>}
          helper={creating ? 'Tab through details · Enter to save · Esc to cancel' : undefined}
        />
      </div>
    </ChakraProvider>
  );
};

export const SavedInline: Story = () => <Example />;
export const CreatingInline: Story = () => <Example creating />;
export const CompactSidebar: Story = () => <Example density="compact" />;
export const Reference: Story = () => <Example density="reference" />;
export const BoardCard: Story = () => <Example density="board" />;
