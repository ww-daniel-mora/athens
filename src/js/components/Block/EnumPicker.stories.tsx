import * as React from 'react';
import { expect, fn, userEvent, waitFor, within } from 'storybook/test';
import { Box, Button } from '@chakra-ui/react';
import preview from '../../../../.storybook/preview';
import { EnumPicker } from './EnumPicker';

const meta = preview.meta({ component: EnumPicker });

const plants = ['Bean', 'Chard', 'Lettuce', 'Pumpkin', 'Radish', 'Tomato'];

/** While the list closes it keeps its size, so it does not cover what is being pressed. */
export const StaysSmallWhileClosing = meta.story({
  render: () => (
    <Box minHeight="20rem">
      <EnumPicker value="" options={plants} placeholder="Plant" onSelectExisting={fn()} onCreateNew={fn()} />
      <Button marginTop="12rem">Search</Button>
    </Box>
  ),
  play: async ({ canvasElement }) => {
    const body = within(canvasElement.ownerDocument.body);
    const field = body.getByPlaceholderText('Plant');
    const options = () => canvasElement.ownerDocument.querySelectorAll('[role="option"]').length;
    await userEvent.click(field);
    await userEvent.type(field, 'Tom');
    await waitFor(() => expect(options()).toBe(1));
    await userEvent.click(body.getByRole('button', { name: 'Search' }));
    await waitFor(() => expect(field).toHaveAttribute('aria-expanded', 'false'));
    await expect(options()).toBe(1);
    await userEvent.click(field);
    await waitFor(() => expect(field).toHaveAttribute('aria-expanded', 'true'));
  },
});
