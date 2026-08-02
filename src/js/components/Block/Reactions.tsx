import React from "react";
import {
  Button, ButtonGroup, Text, Box,
} from "@chakra-ui/react";
import { formatList } from '@/utils/formatList';
import { EmojiPickerPopover } from '@/EmojiPicker/EmojiPicker';
import { SimpleTooltip } from '@/utils/SimpleTooltip';

type ReactionId = string;
type UserId = string;
type Reaction = [ReactionId, UserId[]];

export interface ReactionsProps {
  reactions: Reaction[];
  currentUser: UserId;
  onToggleReaction: (reactionItem: ReactionId, user: UserId) => void;
}

interface ReactionItemProps {
  key?: React.Key,
  reaction: Reaction,
  currentUser: UserId
  onToggleReaction: (reactionItem: ReactionId, userId: UserId) => void,
}

const ReactionItem = ({ reaction, onToggleReaction, currentUser }: ReactionItemProps) => {
  const reactionItem: ReactionId = reaction[0];
  const users: UserId[] = reaction[1];
  const usersCount: number = reaction[1].length;
  const isFromCurrentUser: boolean = users.includes(currentUser);
  const tooltipText: string = `${formatList(users) || "Someone"} reacted with ${reactionItem}`

  return <SimpleTooltip label={tooltipText}>
    <Button
      key={reactionItem}
      display="flex"
      gap={1}
      px={1}
      position="relative"
      variant={isFromCurrentUser ? "outline" : "ghost"}
      onClick={() => onToggleReaction(reactionItem, currentUser)}
    >
      <Box position="absolute" inset={0} />
      <Text transform="scale(1.125)" fontSize="md">{reactionItem}</Text>
      <Text fontSize="xs" color="foreground.secondary">{usersCount < 10 ? usersCount : "9+"}</Text>
    </Button>
  </SimpleTooltip>
}

export const Reactions = ({ reactions, onToggleReaction, currentUser }: ReactionsProps): React.JSX.Element | null => {
  if (!reactions.length) return null;

  return (
    <ButtonGroup
      className="block-reactions"
      gridArea="reactions"
      size="xs"
      mb={1}
      gap="-1px"
      // isAttached={true}
      borderRadius="md"
    >
      {reactions.map(reaction => (<ReactionItem
        key={reaction[0]}
        reaction={reaction}
        onToggleReaction={onToggleReaction}
        currentUser={currentUser}
      />))}
      <EmojiPickerPopover onEmojiSelected={(event) => onToggleReaction(event.detail.unicode, currentUser)} />
    </ButtonGroup>
  );
};
