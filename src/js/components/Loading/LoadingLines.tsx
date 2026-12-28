import { Box, Text, VStack } from '@chakra-ui/react';
import { keyframes } from '@emotion/react';

const appear = keyframes`
  from { opacity: 0; }
  to { opacity: 1; }
`;

const widths = ["70%", "85%", "45%"];

/**
 * Grey lines in the place of blocks that are on their way. They show after a moment, as
 * most blocks are here before that. Without a connection there is a text instead.
 */
export const LoadingLines = ({ isOffline = false }: { isOffline?: boolean }) => (
  <Box
    role="status"
    className="loading-lines"
    px={4}
    py={2}
    animation={`${appear} 0.2s ease-out 0.4s backwards`}
  >
    {isOffline
      ? <Text color="foreground.secondary">Some of this is not on this device. It loads when there is a connection.</Text>
      : (
        <VStack align="stretch" gap={4} role="img" aria-label="Loading">
          {widths.map(width => (
            <Box key={width} height="0.75em" width={width} borderRadius="sm" bg="separator.divider" />
          ))}
        </VStack>
      )}
  </Box>
);
