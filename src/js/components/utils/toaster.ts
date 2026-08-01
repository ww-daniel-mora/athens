import { createToaster } from '@chakra-ui/react';

// Shared across both the CLJS layer (athens.util, which renders the <Toaster> for this store
// once at the app root) and any TSX component that wants to show a toast (e.g. AppToolbar's
// "Comments hidden/shown" message) - v3's createToaster store has no bare-callable form the way
// v2's useToast()-returned function did, so every caller uses toaster.create/toaster.update
// directly instead of a hook.
export const toaster = createToaster({ placement: 'bottom' });
