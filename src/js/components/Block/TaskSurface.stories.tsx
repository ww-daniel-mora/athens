import * as React from 'react';
import type { Story } from '@ladle/react';
import { Badge, ChakraProvider, Flex, Input, Text } from '@chakra-ui/react';
import { theme } from '../../theme/theme';
import { TaskSurface, TaskDensity } from './TaskSurface';
import { Taskbox } from './Taskbox';

const statuses = ['To Do', 'Doing', 'Blocked', 'Done', 'Cancelled'];

const Example = ({
  density = 'inline', creating = false, editing = false,
  title = 'Write the launch notes', populated = true,
}: { density?: TaskDensity; creating?: boolean; editing?: boolean; title?: string; populated?: boolean }) => {
  const [status, setStatus] = React.useState('To Do');
  return (
    <ChakraProvider value={theme}>
      <div style={{ maxWidth: density === 'compact' ? 280 : 720, padding: 24 }}>
        <TaskSurface
          density={density}
          creating={creating}
          editing={editing}
          status={<Taskbox status={status} options={statuses} onChange={setStatus} />}
          title={<Text fontWeight="medium" lineHeight="base">{title}</Text>}
          metadata={populated
            ? <><Text>Taylor</Text><Badge>roadmap</Badge><Text>Fri, Aug 21</Text><Badge>High</Badge></>
            : <Text>Taylor</Text>}
        />
      </div>
    </ChakraProvider>
  );
};

export const SavedInline: Story = () => <Example />;
export const CreatingInline: Story = () => <Example creating />;
export const Defaulted: Story = () => <Example populated={false} />;
export const PopulatedMetadata: Story = () => <Example populated />;
export const EditingTitle: Story = () => <Example editing />;
export const CompactSidebar: Story = () => <Example density="compact" />;
export const Reference: Story = () => <Example density="reference" />;
export const BoardCard: Story = () => <Example density="board" />;
export const WrappedInlineTitle: Story = () => (
  <Example title="Write the launch notes and confirm every milestone with the product and engineering teams" />
);

export const OptionalFieldTraversal: Story = () => {
  const fields = ['title', 'assignee', 'tags', 'due date', 'priority'];
  const [step, setStep] = React.useState(0);
  const move = (event: React.KeyboardEvent) => {
    if (event.key !== 'Tab') return;
    event.preventDefault();
    setStep((current) => Math.max(0, Math.min(fields.length - 1, current + (event.shiftKey ? -1 : 1))));
  };
  return (
    <ChakraProvider value={theme}>
      <div style={{ maxWidth: 720, padding: 24 }}>
        <TaskSurface
          editing
          status={<Taskbox status="To Do" options={statuses} onChange={() => undefined} />}
          title={<Input autoFocus aria-label="Task title" defaultValue="Write the launch notes" onKeyDown={move} variant="flushed" />}
          metadata={
            <Flex align="center" gap={1.5} flexWrap="wrap" onKeyDown={move}>
              {step === 1 ? <Input aria-label="Assignee" defaultValue="Taylor" width="9rem" /> : <Text>Taylor</Text>}
              {step === 2 && <Input aria-label="Tags" placeholder="Add tags…" width="9rem" />}
              {step === 3 && <Input aria-label="Due date" type="date" width="10rem" />}
              {step === 4 && <Input aria-label="Priority" placeholder="Priority" width="9rem" />}
            </Flex>
          }
        />
        <Text mt={3} fontSize="xs" color="foreground.secondary">Active: {fields[step]}</Text>
      </div>
    </ChakraProvider>
  );
};

export const NestedNotes: Story = () => (
  <ChakraProvider value={theme}>
    <div style={{ maxWidth: 720, padding: 24 }}>
      <TaskSurface
        status={<Taskbox status="To Do" options={statuses} onChange={() => undefined} />}
        title={<Text fontWeight="medium">Write the launch notes</Text>}
        metadata={<Text>Taylor</Text>}
      />
      <Flex direction="column" gap={2} marginInlineStart={10} marginTop={2}>
        <Text>• Coordinate [[Launch planning]] before Tuesday.</Text>
        <Text>• Ask @Sarah to review ((milestone-block)).</Text>
      </Flex>
    </div>
  </ChakraProvider>
);

export const NarrowInline: Story = () => (
  <div style={{ maxWidth: 260 }}><Example title="Write the launch notes and confirm every milestone" /></div>
);
