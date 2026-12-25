import * as React from 'react';
import { Button, Center, Heading, Text } from '@chakra-ui/react';
import { ErrorBoundary } from 'react-error-boundary';

const Fallback = () => (
  <Center role="alert" height="var(--app-height)" gap={4} flexDirection="column" textAlign="center" p={4}>
    <Heading size="lg">Something went wrong</Heading>
    <Text color="foreground.secondary">Reload the page to continue.</Text>
    <Button onClick={() => window.location.reload()}>Reload</Button>
  </Center>
);

/** The last resort: without it, one component that throws leaves a blank page. */
export const AppErrorBoundary = ({ children }: React.PropsWithChildren) => (
  <ErrorBoundary FallbackComponent={Fallback}>{children}</ErrorBoundary>
);
