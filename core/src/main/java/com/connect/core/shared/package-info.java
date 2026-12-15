/**
 * Cross-cutting building blocks (error model, request correlation) that every module may use.
 * Must not depend on any feature module.
 */
@ApplicationModule(type = ApplicationModule.Type.OPEN)
package com.connect.core.shared;

import org.springframework.modulith.ApplicationModule;
