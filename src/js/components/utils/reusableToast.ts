/**
 * Creates or updates a toast message with the given options.
 * @param toaster The v3 toaster store (see components/utils/toaster.ts) - has .create/.update,
 *   not a bare-callable function the way v2's useToast()-returned "toast" fn was.
 * @param ref The ref to store the toast id
 * @param props Toast options (title/description/type/etc, plus this shim's own onCloseComplete)
 */
export const reusableToast = (toaster, ref, props) => {
  // v3's toast Options has no onCloseComplete - the closest equivalent is onStatusChange firing
  // with status "unmounted" (see @zag-js/toast's StatusChangeDetails).
  const { onCloseComplete, ...restProps } = props;
  const options = {
    ...restProps,
    onStatusChange: (details) => {
      if (details.status === "unmounted") {
        onCloseComplete && onCloseComplete();
        ref.current = null;
      }
    },
  };

  if (ref.current) {
    toaster.update(ref.current, options);
  } else {
    ref.current = toaster.create(options);
  }
}
