import * as React from 'react';
import { Agentation } from 'agentation';

/**
 * Browser-local visual feedback for debug builds.
 *
 * The CLJS root gates this component with goog.DEBUG. It is additionally
 * opt-in because an annotation overlay intentionally intercepts page input;
 * development and e2e behavior must remain identical until a reviewer asks
 * for that tool. No sync endpoint or webhook is configured.
 */
export const DevAgentation = () => {
  const params = new URLSearchParams(window.location.search);
  const enabled = params.get('agentation') === '1'
    || window.localStorage.getItem('athens.agentation.enabled') === 'true';

  return enabled ? <Agentation /> : null;
};
