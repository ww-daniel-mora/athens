import preview from '../../../../.storybook/preview';
import * as React from 'react';
import { expect, fn } from 'storybook/test';
import { LinkOffer, LinkOffers } from './LinkOffers';

const meta = preview.meta({ component: LinkOffers });

const TEXT = 'The backups failed, and the box in the basement is running hot again. Ask Ada.';
const OFFERS: LinkOffer[] = [
  { title: 'Backups', said: 'backups', at: 4, new: false, picked: true },
  { title: 'Home server', said: 'box in the basement', at: 28, new: false, picked: false },
];
const NEW_PAGE: LinkOffer = { title: 'Ada', said: 'Ada', at: 74, new: true, picked: false };

const Page = ({ offers = OFFERS, onLink = () => { }, onClose = () => { }, editing = false }) => {
  const [now, setNow] = React.useState(offers);
  return (
    <>
      <div className="block-container" data-uid="b1">
        <div className="block-content" style={{ width: 320 }}>
          {editing
            ? <textarea aria-label="Block" defaultValue={TEXT} style={{ width: '100%', height: 90, border: 0, padding: 0 }} />
            : <span>{TEXT}</span>}
        </div>
      </div>
      <LinkOffers
        uid="b1"
        offers={now}
        onPick={(title, picked) => setNow(now.map(offer => (offer.title === title ? { ...offer, picked } : offer)))}
        onLink={onLink}
        onClose={onClose}
      />
    </>
  );
};

export const Offers = meta.story({
  render: () => <Page />,
  play: async ({ canvas, userEvent }) => {
    await expect(CSS.highlights.get('link-offer-picked')!.size).toBe(1);
    await expect(String([...CSS.highlights.get('link-offer-other')!][0])).toBe('box in the basement');
    await userEvent.click(canvas.getByRole('checkbox', { name: /Home server/ }));
    await canvas.findByRole('button', { name: 'Link 2' });
    await expect(CSS.highlights.get('link-offer-picked')!.size).toBe(2);
  },
});

export const WhileTheBlockIsEdited = meta.story({
  render: () => <Page editing />,
  play: async ({ canvas, userEvent }) => {
    const field = canvas.getByRole('textbox', { name: 'Block' });
    await expect(field.style.backgroundImage).toContain('linear-gradient');
    await userEvent.clear(field);
    await expect(field.style.backgroundImage).toBe('');
  },
});

const close = fn();
export const NothingPicked = meta.story({
  render: () => <Page offers={[OFFERS[1]]} onClose={close} />,
  play: async ({ canvas, userEvent }) => {
    await expect(canvas.getByRole('button', { name: 'Link' })).toBeDisabled();
    await userEvent.click(canvas.getByRole('button', { name: 'Close' }));
    await expect(close).toHaveBeenCalledOnce();
  },
});

export const WithANewPage = meta.story({ render: () => <Page offers={[...OFFERS, NEW_PAGE]} /> });

export const Many = meta.story({
  render: () => (
    <Page
      offers={Array.from({ length: 9 }, (_, i) => ({
        title: `Everything about the garden behind the old house, part ${i + 1}`, said: `garden ${i}`, at: 0, new: false, picked: i % 2 === 0,
      }))}
    />
  ),
});
