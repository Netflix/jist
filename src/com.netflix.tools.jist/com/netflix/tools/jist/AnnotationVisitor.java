/*
 * Copyright 2026 Netflix, Inc.
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package com.netflix.tools.jist;

import module java.base;

import java.lang.classfile.Annotation;
import java.lang.classfile.AnnotationValue;
import java.lang.classfile.AttributedElement;
import java.lang.classfile.TypeAnnotation;
import java.lang.classfile.attribute.AnnotationDefaultAttribute;
import java.lang.classfile.attribute.RuntimeInvisibleAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeInvisibleParameterAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeInvisibleTypeAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleParameterAnnotationsAttribute;
import java.lang.classfile.attribute.RuntimeVisibleTypeAnnotationsAttribute;

/** Visits annotation references, stopping when a visit returns true. */
interface AnnotationVisitor {
    boolean visitType(ClassDesc type);

    default boolean visitField(ClassDesc owner, String name) {
        return false;
    }

    default boolean visitMethod(ClassDesc owner, String name) {
        return false;
    }

    default boolean visitMetadata(AttributedElement element) {
        for (var attribute : element.attributes()) {
            boolean found = switch (attribute) {
                case RuntimeVisibleAnnotationsAttribute annotations -> visitAnnotations(annotations.annotations());
                case RuntimeInvisibleAnnotationsAttribute annotations -> visitAnnotations(annotations.annotations());
                case RuntimeVisibleTypeAnnotationsAttribute annotations -> visitTypeAnnotations(annotations.annotations());
                case RuntimeInvisibleTypeAnnotationsAttribute annotations -> visitTypeAnnotations(annotations.annotations());
                case RuntimeVisibleParameterAnnotationsAttribute parameters -> visitParameters(parameters.parameterAnnotations());
                case RuntimeInvisibleParameterAnnotationsAttribute parameters -> visitParameters(parameters.parameterAnnotations());
                case AnnotationDefaultAttribute value -> visitValue(value.defaultValue());
                default -> false;
            };
            if (found) return true;
        }
        return false;
    }

    private boolean visitAnnotations(List<Annotation> annotations) {
        for (var annotation : annotations) {
            if (visitAnnotation(annotation)) return true;
        }
        return false;
    }

    private boolean visitTypeAnnotations(List<TypeAnnotation> annotations) {
        for (var annotation : annotations) {
            if (visitAnnotation(annotation.annotation())) return true;
        }
        return false;
    }

    private boolean visitParameters(List<List<Annotation>> parameters) {
        for (var annotations : parameters) {
            if (visitAnnotations(annotations)) return true;
        }
        return false;
    }

    private boolean visitAnnotation(Annotation annotation) {
        var type = annotation.classSymbol();
        if (visitType(type)) return true;
        for (var element : annotation.elements()) {
            if (visitMethod(type, element.name().stringValue()) || visitValue(element.value())) return true;
        }
        return false;
    }

    private boolean visitValue(AnnotationValue value) {
        return switch (value) {
            case AnnotationValue.OfClass type -> visitType(type.classSymbol());
            case AnnotationValue.OfEnum enumeration -> visitType(enumeration.classSymbol())
                    || visitField(enumeration.classSymbol(), enumeration.constantName().stringValue());
            case AnnotationValue.OfAnnotation nested -> visitAnnotation(nested.annotation());
            case AnnotationValue.OfArray array -> {
                boolean found = false;
                for (var item : array.values()) {
                    if (visitValue(item)) {
                        found = true;
                        break;
                    }
                }
                yield found;
            }
            default -> false;
        };
    }
}
