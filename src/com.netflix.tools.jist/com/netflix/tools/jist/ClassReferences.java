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

import java.lang.classfile.Attributes;
import java.lang.classfile.ClassModel;
import java.lang.classfile.ClassSignature;
import java.lang.classfile.MethodSignature;
import java.lang.classfile.Signature;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MethodTypeEntry;
import java.lang.classfile.constantpool.NameAndTypeEntry;

final class ClassReferences implements AnnotationVisitor {
    private final Set<String> names = new LinkedHashSet<>();

    static Set<String> collect(List<ClassModel> models) {
        var references = new ClassReferences();
        for (var model : models) {
            references.read(model);
        }
        models.forEach(model -> references.names.remove(model.thisClass().asInternalName().replace('/', '.').replace('$', '.')));
        return references.names;
    }

    private void read(ClassModel model) {
        for (var entry : model.constantPool()) {
            switch (entry) {
                case ClassEntry type -> descriptor(type.asSymbol().descriptorString());
                case NameAndTypeEntry member -> descriptor(member.type().stringValue());
                case MethodTypeEntry method -> descriptor(method.descriptor().stringValue());
                default -> {}
            }
        }
        visitMetadata(model);
        model.findAttribute(Attributes.signature()).ifPresent(attribute -> classSignature(attribute.asClassSignature()));
        for (var field : model.fields()) {
            descriptor(field.fieldType().stringValue());
            visitMetadata(field);
            field.findAttribute(Attributes.signature()).ifPresent(attribute -> signature(attribute.asTypeSignature()));
        }
        for (var method : model.methods()) {
            descriptor(method.methodType().stringValue());
            visitMetadata(method);
            method.findAttribute(Attributes.signature()).ifPresent(attribute -> methodSignature(attribute.asMethodSignature()));
            method.code().ifPresent(code -> {
                visitMetadata(code);
                code.findAttribute(Attributes.localVariableTable()).ifPresent(attribute -> attribute.localVariables()
                        .forEach(variable -> descriptor(variable.type().stringValue())));
                code.findAttribute(Attributes.localVariableTypeTable()).ifPresent(attribute -> attribute.localVariableTypes()
                        .forEach(variable -> signature(Signature.parseFrom(variable.signature().stringValue()))));
            });
        }
        model.findAttribute(Attributes.record()).ifPresent(attribute -> attribute.components().forEach(component -> {
            descriptor(component.descriptor().stringValue());
            visitMetadata(component);
            component.findAttribute(Attributes.signature()).ifPresent(value -> signature(value.asTypeSignature()));
        }));
    }

    private void descriptor(String descriptor) {
        if (descriptor.startsWith("(")) {
            methodSignature(MethodSignature.parseFrom(descriptor));
        } else {
            signature(Signature.parseFrom(descriptor));
        }
    }

    private void classSignature(ClassSignature signature) {
        signature.typeParameters().forEach(this::parameter);
        signature(signature.superclassSignature());
        signature.superinterfaceSignatures().forEach(this::signature);
    }

    private void methodSignature(MethodSignature signature) {
        signature.typeParameters().forEach(this::parameter);
        signature.arguments().forEach(this::signature);
        signature(signature.result());
        signature.throwableSignatures().forEach(type -> signature((Signature) type));
    }

    private void parameter(Signature.TypeParam parameter) {
        parameter.classBound().ifPresent(this::signature);
        parameter.interfaceBounds().forEach(this::signature);
    }

    private void signature(Signature signature) {
        switch (signature) {
            case Signature.ClassTypeSig type -> {
                var descriptor = type.classDesc().descriptorString();
                names.add(descriptor.substring(1, descriptor.length() - 1).replace('/', '.').replace('$', '.'));
                type.outerType().ifPresent(this::signature);
                type.typeArgs().forEach(argument -> {
                    if (argument instanceof Signature.TypeArg.Bounded bounded) signature(bounded.boundType());
                });
            }
            case Signature.ArrayTypeSig array -> signature(array.componentSignature());
            default -> {}
        }
    }

    @Override
    public boolean visitType(ClassDesc type) {
        descriptor(type.descriptorString());
        return false;
    }
}
